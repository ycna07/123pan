<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { toDataURL } from 'qrcode'
import {
  Eye,
  EyeOff,
  KeyRound,
  LoaderCircle,
  LockKeyhole,
  QrCode,
  RefreshCw,
  UserRound
} from 'lucide-vue-next'
import type { AuthStatus, QrLoginStateStatus } from '@123pan/shared-types'
import { PanNative, type QrPollResult } from '@/api/native'

const emit = defineEmits<{
  authenticated: [status: AuthStatus]
}>()

type LoginMode = 'password' | 'qr' | 'token'

const mode = ref<LoginMode>('password')
const passport = ref('')
const password = ref('')
const showPassword = ref(false)
const loading = ref(false)
const error = ref('')

const token = ref('')
const tokenLoading = ref(false)
const tokenError = ref('')

const qrImage = ref('')
const qrUniID = ref('')
const qrStatus = ref<QrLoginStateStatus>('waiting')
const qrLoading = ref(false)
const qrError = ref('')
let qrTimer: ReturnType<typeof setInterval> | null = null
let qrPolling = false

const qrStatusText: Record<QrLoginStateStatus, string> = {
  waiting: '打开 123Pan App 扫一扫',
  scanned: '已扫码，请在手机上确认',
  logging: '正在登录…',
  cancelled: '二维码已取消，请刷新重试',
  expired: '二维码已失效，请刷新重试'
}

async function submit(): Promise<void> {
  if (loading.value) return
  error.value = ''
  if (!passport.value.trim()) {
    error.value = '请输入手机号或邮箱'
    return
  }
  if (!password.value) {
    error.value = '请输入密码'
    return
  }
  loading.value = true
  try {
    const status = await PanNative.login({
      passport: passport.value.trim(),
      password: password.value
    })
    emit('authenticated', status)
  } catch (reason) {
    error.value = readableError(reason, '登录失败')
  } finally {
    loading.value = false
  }
}

async function submitToken(): Promise<void> {
  if (tokenLoading.value) return
  tokenError.value = ''
  if (!token.value.trim()) {
    tokenError.value = '请输入 Token'
    return
  }
  tokenLoading.value = true
  try {
    const status = await PanNative.loginWithToken({ token: token.value.trim() })
    emit('authenticated', status)
  } catch (reason) {
    tokenError.value = readableError(reason, 'Token 登录失败')
  } finally {
    tokenLoading.value = false
  }
}

async function startQr(): Promise<void> {
  stopQr()
  qrError.value = ''
  qrLoading.value = true
  qrStatus.value = 'waiting'
  try {
    const session = await PanNative.qrStart()
    qrUniID.value = session.uniID
    qrImage.value = await toDataURL(session.qrUrl, {
      width: 240,
      margin: 1,
      color: { dark: '#0b0f17', light: '#ffffff' }
    })
    qrTimer = setInterval(() => {
      void pollQr()
    }, 2000)
  } catch (reason) {
    qrError.value = readableError(reason, '获取二维码失败')
  } finally {
    qrLoading.value = false
  }
}

async function pollQr(): Promise<void> {
  if (qrPolling || !qrUniID.value) return
  qrPolling = true
  try {
    const result: QrPollResult = await PanNative.qrPoll({ uniID: qrUniID.value })
    if (result.status === 'success') {
      if (result.authenticated) {
        stopQr()
        emit('authenticated', result)
      }
      return
    }
    qrStatus.value = result.status
    if (result.status === 'cancelled' || result.status === 'expired') {
      stopQr(false)
    }
  } catch (reason) {
    qrError.value = readableError(reason, '查询扫码状态失败')
    stopQr(false)
  } finally {
    qrPolling = false
  }
}

function stopQr(clearSession = true): void {
  if (qrTimer) {
    clearInterval(qrTimer)
    qrTimer = null
  }
  if (clearSession) {
    qrUniID.value = ''
    qrImage.value = ''
  }
}

function switchMode(next: LoginMode): void {
  if (mode.value === next) return
  mode.value = next
}

watch(mode, (value) => {
  if (value === 'qr') {
    void startQr()
  } else {
    stopQr()
  }
})

onBeforeUnmount(() => {
  stopQr()
})

function readableError(reason: unknown, fallback: string): string {
  const raw = reason instanceof Error ? reason.message : String(reason ?? '')
  const cleaned = raw.replace(/^Error invoking remote method '[^']+':\s*(Error:\s*)?/, '').trim()
  return cleaned || fallback
}
</script>

<template>
  <main class="login">
    <div class="brand">
      <div class="brand-mark">123</div>
      <h1>123Pan</h1>
      <p>登录你的 123 云盘账号</p>
    </div>

    <div class="tabs" role="tablist">
      <button
        type="button"
        role="tab"
        :aria-selected="mode === 'password'"
        :class="{ active: mode === 'password' }"
        @click="switchMode('password')"
      >
        <LockKeyhole :size="14" />
        密码
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="mode === 'qr'"
        :class="{ active: mode === 'qr' }"
        @click="switchMode('qr')"
      >
        <QrCode :size="14" />
        扫码
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="mode === 'token'"
        :class="{ active: mode === 'token' }"
        @click="switchMode('token')"
      >
        <KeyRound :size="14" />
        Token
      </button>
    </div>

    <form v-if="mode === 'password'" class="card" @submit.prevent="submit">
      <label class="field">
        <span>账号</span>
        <div class="input-wrap">
          <UserRound :size="17" class="input-icon" />
          <input
            v-model="passport"
            type="text"
            inputmode="email"
            autocomplete="username"
            placeholder="手机号或邮箱"
          />
        </div>
      </label>

      <label class="field">
        <span>密码</span>
        <div class="input-wrap">
          <LockKeyhole :size="17" class="input-icon" />
          <input
            v-model="password"
            :type="showPassword ? 'text' : 'password'"
            autocomplete="current-password"
            placeholder="登录密码"
          />
          <button
            type="button"
            class="eye"
            :aria-label="showPassword ? '隐藏密码' : '显示密码'"
            @click="showPassword = !showPassword"
          >
            <EyeOff v-if="showPassword" :size="17" />
            <Eye v-else :size="17" />
          </button>
        </div>
      </label>

      <p v-if="error" class="error">{{ error }}</p>

      <button class="submit" type="submit" :disabled="loading">
        <LoaderCircle v-if="loading" :size="18" class="spin" />
        <span>{{ loading ? '正在登录…' : '登录' }}</span>
      </button>

      <p class="hint">
        账号密码只用于向 123Pan 换取登录令牌，令牌加密保存在本机 Android Keystore 中。
      </p>
    </form>

    <form v-else-if="mode === 'token'" class="card" @submit.prevent="submitToken">
      <label class="field">
        <span>访问 Token</span>
        <div class="token-wrap">
          <textarea
            v-model="token"
            rows="4"
            spellcheck="false"
            autocomplete="off"
            placeholder="粘贴 123Pan 的 Bearer Token"
          />
        </div>
      </label>

      <p v-if="tokenError" class="error">{{ tokenError }}</p>

      <button class="submit" type="submit" :disabled="tokenLoading">
        <LoaderCircle v-if="tokenLoading" :size="18" class="spin" />
        <span>{{ tokenLoading ? '正在验证…' : '使用 Token 登录' }}</span>
      </button>

      <p class="hint">适合密码登录被风控或需要快速验证账号的场景；Token 会以加密形式保存在本机。</p>
    </form>

    <div v-else class="card qr-card">
      <div class="qr-frame">
        <LoaderCircle v-if="qrLoading" :size="28" class="spin qr-loading" />
        <img v-else-if="qrImage" :src="qrImage" alt="123Pan 登录二维码" />
        <QrCode v-else :size="48" class="qr-placeholder" />
      </div>

      <p v-if="qrError" class="error">{{ qrError }}</p>

      <p v-else class="qr-status" :class="{ active: qrStatus === 'scanned' }">
        <LoaderCircle
          v-if="qrStatus === 'scanned' || qrStatus === 'logging'"
          :size="14"
          class="spin"
        />
        {{ qrStatusText[qrStatus] }}
      </p>

      <button type="button" class="refresh" :disabled="qrLoading" @click="startQr">
        <RefreshCw :size="15" :class="{ spin: qrLoading }" />
        刷新二维码
      </button>

      <p class="hint">二维码来自 123Pan 官方登录接口，扫码后请在手机上确认登录。</p>
    </div>
  </main>
</template>

<style scoped>
.login {
  display: flex;
  min-height: 100%;
  flex-direction: column;
  justify-content: center;
  gap: 22px;
  padding: calc(28px + var(--safe-top)) 22px calc(28px + var(--safe-bottom));
}

.brand {
  text-align: center;
}

.brand-mark {
  display: grid;
  width: 78px;
  height: 78px;
  margin: 0 auto 16px;
  place-items: center;
  border-radius: 24px;
  background: linear-gradient(135deg, #5b8cff, #8f6bff);
  color: #fff;
  font-size: 28px;
  font-weight: 800;
  letter-spacing: -1px;
  box-shadow: 0 18px 44px rgba(91, 140, 255, 0.28);
}

h1 {
  margin: 0;
  font-size: 26px;
  letter-spacing: -0.5px;
}

.brand p {
  margin: 8px 0 0;
  color: var(--muted);
  font-size: 14px;
}

.tabs {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 4px;
  padding: 4px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: var(--bg-soft);
}

.tabs button {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 9px;
  border-radius: 9px;
  color: var(--muted);
  font-size: 13px;
}

.tabs button.active {
  background: var(--surface);
  color: var(--text);
  box-shadow: 0 1px 0 rgba(255, 255, 255, 0.04) inset;
}

.card {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 20px;
  border: 1px solid var(--border);
  border-radius: 20px;
  background: var(--surface);
}

.field {
  display: flex;
  flex-direction: column;
  gap: 8px;
  color: var(--muted);
  font-size: 13px;
}

.input-wrap {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 14px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: var(--bg-soft);
}

.input-wrap:focus-within {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px var(--primary-soft);
}

.input-icon {
  flex-shrink: 0;
  color: var(--dim);
}

input {
  width: 100%;
  padding: 13px 0;
  border: 0;
  background: transparent;
  color: var(--text);
}

.token-wrap {
  padding: 4px 12px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: var(--bg-soft);
}

.token-wrap:focus-within {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px var(--primary-soft);
}

textarea {
  width: 100%;
  padding: 10px 0;
  border: 0;
  background: transparent;
  color: var(--text);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 11px;
  line-height: 1.5;
  outline: none;
  resize: vertical;
}

textarea::placeholder {
  color: var(--dim);
}

input::placeholder {
  color: var(--dim);
}

.eye {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  padding: 6px;
  color: var(--muted);
}

.error {
  margin: 0;
  padding: 10px 12px;
  border-radius: 10px;
  background: rgba(255, 107, 107, 0.12);
  color: var(--error);
  font-size: 13px;
}

.submit {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  margin-top: 4px;
  padding: 14px;
  border-radius: 12px;
  background: linear-gradient(135deg, #5b8cff, #7a6bff);
  color: #fff;
  font-size: 15px;
  font-weight: 600;
  box-shadow: 0 10px 24px rgba(91, 140, 255, 0.22);
}

.submit:disabled {
  opacity: 0.65;
}

.hint {
  margin: 0;
  color: var(--dim);
  font-size: 11px;
  line-height: 1.6;
}

.qr-card {
  align-items: center;
  gap: 14px;
}

.qr-frame {
  display: grid;
  width: 248px;
  height: 248px;
  place-items: center;
  padding: 4px;
  border-radius: 16px;
  background: #fff;
}

.qr-frame img {
  width: 240px;
  height: 240px;
  border-radius: 10px;
}

.qr-loading,
.qr-placeholder {
  color: #0b0f17;
}

.qr-status {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--muted);
  font-size: 13px;
}

.qr-status.active {
  color: var(--primary);
}

.refresh {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 14px;
  border: 1px solid var(--border);
  border-radius: 9px;
  color: var(--muted);
  font-size: 12px;
}

.refresh:disabled {
  opacity: 0.6;
}

.spin {
  animation: spin 0.9s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
