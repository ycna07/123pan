<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { StatusBar, Style } from '@capacitor/status-bar'
import type { AuthStatus } from '@123pan/shared-types'
import { PanNative } from '@/api/native'
import LoginView from '@/components/LoginView.vue'
import DriveView from '@/components/DriveView.vue'

const status = ref<AuthStatus | null>(null)
const ready = ref(false)

onMounted(async () => {
  try {
    await StatusBar.setStyle({ style: Style.Dark })
    await StatusBar.setBackgroundColor({ color: '#0b0f17' })
  } catch {
    /* 非原生环境忽略 */
  }
  try {
    status.value = await PanNative.getAuthStatus()
  } catch {
    status.value = { authenticated: false }
  } finally {
    ready.value = true
  }
})

function onAuthenticated(next: AuthStatus): void {
  status.value = next
}

async function onLogout(): Promise<void> {
  try {
    status.value = await PanNative.logout()
  } catch {
    status.value = { authenticated: false }
  }
}
</script>

<template>
  <div class="app-root">
    <div v-if="!ready" class="splash">
      <div class="splash-mark">123</div>
      <div class="splash-text">正在打开 123Pan…</div>
    </div>
    <LoginView v-else-if="!status?.authenticated" @authenticated="onAuthenticated" />
    <DriveView v-else :status="status" @logout="onLogout" />
  </div>
</template>

<style scoped>
.app-root {
  height: 100%;
  background: var(--bg);
}

.splash {
  display: flex;
  height: 100%;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 16px;
}

.splash-mark {
  display: grid;
  width: 72px;
  height: 72px;
  place-items: center;
  border-radius: 22px;
  background: linear-gradient(135deg, #5b8cff, #8f6bff);
  color: #fff;
  font-size: 26px;
  font-weight: 800;
  letter-spacing: -1px;
  box-shadow: 0 16px 40px rgba(91, 140, 255, 0.28);
}

.splash-text {
  color: var(--muted);
  font-size: 13px;
}
</style>
