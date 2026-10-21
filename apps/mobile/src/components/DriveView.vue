<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { Component } from 'vue'
import { App as CapacitorApp } from '@capacitor/app'
import type { PluginListenerHandle } from '@capacitor/core'
import {
  AlertCircle,
  Archive,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Download,
  File as FileIcon,
  FileText,
  Film,
  Folder,
  FolderOpen,
  HardDrive,
  Image as ImageIcon,
  LoaderCircle,
  LogOut,
  Music,
  Play,
  RefreshCw,
  Search,
  X
} from 'lucide-vue-next'
import type { AuthStatus, DriveFileType, DriveItem, StorageUsage } from '@123pan/shared-types'
import { PanNative, type DownloadProgress } from '@/api/native'
import { formatDate, formatSize } from '@/utils/format'

const props = defineProps<{
  status: AuthStatus
}>()

const emit = defineEmits<{
  logout: []
}>()

const stack = ref<Array<{ id: string | null; name: string }>>([{ id: null, name: '全部文件' }])
const items = ref<DriveItem[]>([])
const loading = ref(false)
const error = ref('')
const search = ref('')
const searchResults = ref<DriveItem[] | null>(null)
const searching = ref(false)
const usage = ref<StorageUsage | null>(null)
const downloads = ref(new Map<string, { name: string; percent: number }>())
const toast = ref<{ message: string; error: boolean } | null>(null)

let searchTimer: ReturnType<typeof setTimeout> | null = null
let toastTimer: ReturnType<typeof setTimeout> | null = null
let progressHandle: PluginListenerHandle | null = null
let backHandle: PluginListenerHandle | null = null

const currentFolderId = computed(() => stack.value[stack.value.length - 1]?.id ?? null)
const isSearching = computed(() => searchResults.value !== null)
const visibleItems = computed(() => searchResults.value ?? items.value)
const usagePercent = computed(() => {
  if (!usage.value || usage.value.permanent <= 0) return 0
  return Math.min(100, (usage.value.used / usage.value.permanent) * 100)
})
const displayName = computed(() => props.status.nickname || props.status.account || '用户')
const initial = computed(() => displayName.value.slice(0, 1).toUpperCase())
const activeDownloads = computed(() => [...downloads.value.entries()])

const ICONS: Record<DriveFileType, Component> = {
  folder: Folder,
  video: Film,
  image: ImageIcon,
  audio: Music,
  doc: FileText,
  archive: Archive,
  other: FileIcon
}

function fileIcon(item: DriveItem): Component {
  if (item.type === 'folder') return Folder
  return ICONS[item.type] ?? FileIcon
}

function readError(reason: unknown, fallback = '操作失败'): string {
  const raw = reason instanceof Error ? reason.message : String(reason ?? '')
  return raw.replace(/^Error invoking remote method '[^']+':\s*(Error:\s*)?/, '').trim() || fallback
}

function showToast(message: string, isError = false): void {
  toast.value = { message, error: isError }
  if (toastTimer) clearTimeout(toastTimer)
  toastTimer = setTimeout(() => {
    toast.value = null
  }, 2600)
}

async function loadFolder(folderId: string | null): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    items.value = (await PanNative.listFiles({ parentId: folderId })).files
  } catch (reason) {
    error.value = readError(reason, '加载文件列表失败')
  } finally {
    loading.value = false
  }
}

async function loadUsage(): Promise<void> {
  try {
    usage.value = await PanNative.getUsage()
  } catch {
    usage.value = null
  }
}

function refresh(): void {
  if (isSearching.value) {
    void runSearch(search.value.trim())
    return
  }
  void loadFolder(currentFolderId.value)
}

function openItem(item: DriveItem): void {
  if (item.type === 'folder') {
    stack.value.push({ id: item.id, name: item.name })
    search.value = ''
    searchResults.value = null
    void loadFolder(item.id)
    return
  }
  if (item.type === 'video') void play(item)
}

function goCrumb(index: number): void {
  if (index < stack.value.length - 1) {
    stack.value = stack.value.slice(0, index + 1)
    void loadFolder(currentFolderId.value)
  }
}

function goBack(): boolean {
  if (isSearching.value) {
    search.value = ''
    searchResults.value = null
    return true
  }
  if (stack.value.length > 1) {
    stack.value = stack.value.slice(0, -1)
    void loadFolder(currentFolderId.value)
    return true
  }
  return false
}

async function runSearch(keyword: string): Promise<void> {
  if (!keyword) {
    searchResults.value = null
    searching.value = false
    return
  }
  searching.value = true
  try {
    const result = await PanNative.searchFiles({ keyword })
    if (search.value.trim() === keyword) searchResults.value = result.files
  } catch (reason) {
    showToast(readError(reason, '搜索失败'), true)
  } finally {
    if (search.value.trim() === keyword) searching.value = false
  }
}

watch(search, (value) => {
  if (searchTimer) clearTimeout(searchTimer)
  const keyword = value.trim()
  if (!keyword) {
    searchResults.value = null
    searching.value = false
    return
  }
  searchTimer = setTimeout(() => {
    void runSearch(keyword)
  }, 320)
})

async function download(item: DriveItem): Promise<void> {
  if (downloads.value.has(item.id)) return
  downloads.value.set(item.id, { name: item.name, percent: 0 })
  try {
    const file = await PanNative.downloadFile({ fileId: item.id, name: item.name })
    showToast(`「${file.name}」已保存到系统下载目录`)
  } catch (reason) {
    showToast(readError(reason, '下载失败'), true)
  } finally {
    setTimeout(() => downloads.value.delete(item.id), 1200)
  }
}

async function play(item: DriveItem): Promise<void> {
  try {
    await PanNative.playVideo({ fileId: item.id, name: item.name })
  } catch (reason) {
    showToast(readError(reason, '无法播放该视频'), true)
  }
}

function onDownloadProgress(progress: DownloadProgress): void {
  if (progress.status === 'failed') {
    downloads.value.delete(progress.id)
    if (progress.error) showToast(progress.error, true)
    return
  }
  const percent = progress.total > 0 ? Math.min(100, (progress.received / progress.total) * 100) : 0
  downloads.value.set(progress.id, { name: progress.name, percent })
}

onMounted(async () => {
  progressHandle = await PanNative.addListener('downloadProgress', onDownloadProgress)
  backHandle = await CapacitorApp.addListener('backButton', () => {
    if (!goBack()) void CapacitorApp.exitApp()
  })
  await Promise.all([loadFolder(null), loadUsage()])
})

onBeforeUnmount(() => {
  if (searchTimer) clearTimeout(searchTimer)
  if (toastTimer) clearTimeout(toastTimer)
  void progressHandle?.remove()
  void backHandle?.remove()
})
</script>

<template>
  <div class="drive">
    <header class="top">
      <div class="user-row">
        <div class="avatar">{{ initial }}</div>
        <div class="user-meta">
          <strong>{{ displayName }}</strong>
          <span>{{ status.account || '已登录' }}</span>
        </div>
        <button class="icon-btn" aria-label="退出登录" @click="emit('logout')">
          <LogOut :size="18" />
        </button>
      </div>

      <div v-if="usage" class="usage">
        <div class="usage-row">
          <span class="usage-label"><HardDrive :size="13" /> {{ formatSize(usage.used) }}</span>
          <span>{{ formatSize(usage.permanent) }}</span>
        </div>
        <div class="usage-bar">
          <div class="usage-fill" :style="{ width: `${Math.max(1, usagePercent)}%` }" />
        </div>
      </div>

      <div class="search-box">
        <Search :size="17" class="search-icon" />
        <input v-model="search" type="search" placeholder="搜索全部文件" enterkeyhint="search" />
        <button v-if="search" class="clear" aria-label="清除搜索" @click="search = ''">
          <X :size="16" />
        </button>
      </div>
    </header>

    <div class="toolbar">
      <button v-if="stack.length > 1 || isSearching" class="back" @click="goBack">
        <ChevronLeft :size="18" />
      </button>
      <div v-if="isSearching" class="crumbs">
        <span class="crumb active">搜索「{{ search.trim() }}」</span>
      </div>
      <div v-else class="crumbs">
        <button
          v-for="(crumb, index) in stack"
          :key="crumb.id ?? 'root'"
          class="crumb"
          :class="{ active: index === stack.length - 1 }"
          @click="goCrumb(index)"
        >
          {{ crumb.name }}
          <ChevronRight v-if="index < stack.length - 1" :size="13" class="chev" />
        </button>
      </div>
      <button class="refresh" aria-label="刷新" @click="refresh">
        <RefreshCw :size="17" :class="{ spin: loading || searching }" />
      </button>
    </div>

    <div v-if="loading || searching" class="progress-line" />

    <main class="list">
      <div v-if="error" class="state error-state">
        <AlertCircle :size="22" />
        <p>{{ error }}</p>
        <button class="retry" @click="refresh">重试</button>
      </div>

      <div v-else-if="loading && visibleItems.length === 0" class="state">
        <LoaderCircle :size="26" class="spin" />
        <p>正在加载…</p>
      </div>

      <div v-else-if="visibleItems.length === 0" class="state">
        <FolderOpen :size="30" />
        <p>{{ isSearching ? '没有找到匹配的文件' : '此文件夹为空' }}</p>
      </div>

      <div v-else class="rows">
        <div
          v-for="item in visibleItems"
          :key="item.id"
          class="row"
          :class="{ folder: item.type === 'folder' }"
          @click="openItem(item)"
        >
          <div class="row-icon" :class="`type-${item.type}`">
            <component :is="fileIcon(item)" :size="19" />
          </div>
          <div class="row-meta">
            <div class="row-name">{{ item.name }}</div>
            <div class="row-sub">
              <template v-if="item.type === 'folder'">文件夹</template>
              <template v-else>
                {{ formatSize(item.size) }}
                <span v-if="item.updatedAt"> · {{ formatDate(item.updatedAt) }}</span>
              </template>
            </div>
          </div>
          <div class="row-actions" @click.stop>
            <button
              v-if="item.type === 'video'"
              class="action play"
              aria-label="播放"
              @click="play(item)"
            >
              <Play :size="17" />
            </button>
            <button
              v-if="item.type !== 'folder'"
              class="action"
              :class="{ busy: downloads.has(item.id) }"
              :aria-label="`下载 ${item.name}`"
              :disabled="downloads.has(item.id)"
              @click="download(item)"
            >
              <LoaderCircle v-if="downloads.has(item.id)" :size="17" class="spin" />
              <Download v-else :size="17" />
            </button>
            <ChevronRight v-if="item.type === 'folder'" :size="18" class="row-chev" />
          </div>
        </div>
      </div>
    </main>

    <div v-if="activeDownloads.length > 0" class="download-strip">
      <template v-for="[id, task] in activeDownloads" :key="id">
        <div class="download-item">
          <Download :size="14" class="dl-icon" />
          <span class="dl-name">{{ task.name }}</span>
          <div class="dl-bar">
            <div class="dl-fill" :style="{ width: `${Math.max(2, task.percent)}%` }" />
          </div>
          <span class="dl-percent">{{ Math.round(task.percent) }}%</span>
        </div>
      </template>
    </div>

    <Transition name="toast">
      <div v-if="toast" class="toast" :class="{ error: toast.error }">
        <CheckCircle2 v-if="!toast.error" :size="16" />
        <AlertCircle v-else :size="16" />
        <span>{{ toast.message }}</span>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.drive {
  display: flex;
  height: 100%;
  flex-direction: column;
  background: var(--bg);
}

.top {
  padding: calc(14px + var(--safe-top)) 16px 12px;
  border-bottom: 1px solid var(--border);
  background: linear-gradient(180deg, rgba(20, 27, 43, 0.92), rgba(11, 15, 23, 0.96));
}

.user-row {
  display: flex;
  align-items: center;
  gap: 11px;
}

.avatar {
  display: grid;
  width: 38px;
  height: 38px;
  flex-shrink: 0;
  place-items: center;
  border-radius: 12px;
  background: linear-gradient(135deg, #5b8cff, #8f6bff);
  color: #fff;
  font-weight: 700;
}

.user-meta {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
}

.user-meta strong {
  overflow: hidden;
  font-size: 15px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.user-meta span {
  overflow: hidden;
  color: var(--muted);
  font-size: 11px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.icon-btn {
  display: grid;
  width: 36px;
  height: 36px;
  flex-shrink: 0;
  place-items: center;
  border-radius: 10px;
  color: var(--muted);
}

.icon-btn:active {
  background: var(--surface-hover);
}

.usage {
  margin-top: 12px;
}

.usage-row {
  display: flex;
  justify-content: space-between;
  color: var(--muted);
  font-size: 11px;
}

.usage-label {
  display: flex;
  align-items: center;
  gap: 5px;
}

.usage-bar {
  height: 4px;
  margin-top: 6px;
  overflow: hidden;
  border-radius: 99px;
  background: var(--surface-hover);
}

.usage-fill {
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, #5b8cff, #8f6bff);
  transition: width 0.3s ease;
}

.search-box {
  display: flex;
  align-items: center;
  gap: 9px;
  margin-top: 12px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: 11px;
  background: var(--bg-soft);
}

.search-box:focus-within {
  border-color: var(--primary);
}

.search-icon {
  flex-shrink: 0;
  color: var(--dim);
}

.search-box input {
  width: 100%;
  padding: 10px 0;
  border: 0;
  background: transparent;
  color: var(--text);
  font-size: 14px;
}

.search-box input::placeholder {
  color: var(--dim);
}

.clear {
  display: grid;
  place-items: center;
  padding: 4px;
  color: var(--muted);
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--border);
}

.back,
.refresh {
  display: grid;
  width: 32px;
  height: 32px;
  flex-shrink: 0;
  place-items: center;
  border-radius: 8px;
  color: var(--muted);
}

.back:active,
.refresh:active {
  background: var(--surface-hover);
}

.refresh {
  margin-left: auto;
}

.crumbs {
  display: flex;
  min-width: 0;
  align-items: center;
  overflow-x: auto;
}

.crumb {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  gap: 2px;
  padding: 4px 5px;
  border-radius: 6px;
  color: var(--muted);
  font-size: 13px;
  white-space: nowrap;
}

.crumb.active {
  color: var(--text);
  font-weight: 600;
}

.chev {
  color: var(--dim);
}

.progress-line {
  position: absolute;
  top: 0;
  left: 0;
  z-index: 20;
  width: 45%;
  height: 2px;
  background: var(--primary);
  animation: slide 1s ease-in-out infinite;
}

@keyframes slide {
  0% {
    transform: translateX(-100%);
  }
  100% {
    transform: translateX(240%);
  }
}

.list {
  min-height: 0;
  flex: 1;
  overflow-y: auto;
  padding: 6px 12px calc(90px + var(--safe-bottom));
}

.rows {
  display: flex;
  flex-direction: column;
}

.row {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 10px 6px;
  border-bottom: 1px solid rgba(35, 45, 66, 0.6);
}

.row:active {
  background: var(--surface);
}

.row-icon {
  display: grid;
  width: 38px;
  height: 38px;
  flex-shrink: 0;
  place-items: center;
  border-radius: 10px;
  background: var(--surface);
  color: var(--muted);
}

.row-icon.type-folder {
  background: var(--primary-soft);
  color: var(--primary);
}

.row-icon.type-video {
  background: rgba(244, 184, 96, 0.13);
  color: var(--warning);
}

.row-icon.type-image {
  background: rgba(60, 207, 145, 0.12);
  color: var(--success);
}

.row-icon.type-audio {
  background: rgba(143, 107, 255, 0.14);
  color: #a78bfa;
}

.row-meta {
  min-width: 0;
  flex: 1;
}

.row-name {
  overflow: hidden;
  font-size: 14px;
  font-weight: 500;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-sub {
  margin-top: 2px;
  color: var(--dim);
  font-size: 11px;
}

.row-actions {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  gap: 2px;
}

.action {
  display: grid;
  width: 34px;
  height: 34px;
  place-items: center;
  border-radius: 9px;
  color: var(--muted);
}

.action:active {
  background: var(--surface-hover);
}

.action.play {
  color: var(--primary);
}

.action.busy {
  color: var(--dim);
}

.row-chev {
  color: var(--dim);
}

.state {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 72px 20px;
  color: var(--muted);
  text-align: center;
}

.state p {
  margin: 0;
  font-size: 13px;
}

.error-state {
  color: var(--error);
}

.retry {
  padding: 7px 16px;
  border-radius: 8px;
  background: var(--surface);
  color: var(--text);
  font-size: 13px;
}

.download-strip {
  position: fixed;
  right: 12px;
  bottom: calc(12px + var(--safe-bottom));
  left: 12px;
  z-index: 10;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: 13px;
  background: rgba(20, 27, 43, 0.96);
  backdrop-filter: blur(14px);
}

.download-item {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
}

.dl-icon {
  flex-shrink: 0;
  color: var(--primary);
}

.dl-name {
  max-width: 34%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dl-bar {
  height: 4px;
  min-width: 40px;
  flex: 1;
  overflow: hidden;
  border-radius: 99px;
  background: var(--surface-hover);
}

.dl-fill {
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, #5b8cff, #8f6bff);
  transition: width 0.25s ease;
}

.dl-percent {
  width: 34px;
  flex-shrink: 0;
  color: var(--muted);
  text-align: right;
  font-variant-numeric: tabular-nums;
}

.toast {
  position: fixed;
  right: 18px;
  bottom: calc(84px + var(--safe-bottom));
  left: 18px;
  z-index: 30;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 11px 14px;
  border: 1px solid var(--border);
  border-radius: 11px;
  background: rgba(20, 27, 43, 0.98);
  color: var(--text);
  font-size: 13px;
  box-shadow: 0 10px 30px rgba(0, 0, 0, 0.35);
}

.toast svg {
  flex-shrink: 0;
  color: var(--success);
}

.toast.error {
  color: #ffd7d7;
  border-color: rgba(255, 107, 107, 0.4);
}

.toast.error svg {
  color: var(--error);
}

.toast-enter-active,
.toast-leave-active {
  transition:
    opacity 0.18s ease,
    transform 0.18s ease;
}

.toast-enter-from,
.toast-leave-to {
  opacity: 0;
  transform: translateY(8px);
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
