import type { PluginListenerHandle } from '@capacitor/core'
import { registerPlugin } from '@capacitor/core'
import type { AuthStatus, DriveItem, QrLoginStateStatus, StorageUsage } from '@123pan/shared-types'

export interface DownloadProgress {
  id: string
  name: string
  received: number
  total: number
  status: 'downloading' | 'completed' | 'failed'
  error?: string
}

export interface DownloadedFile {
  id: string
  name: string
  path: string
  size: number
}

export interface PlaybackResult {
  mode: 'stream' | 'cache'
}

export interface QrSession {
  uniID: string
  qrUrl: string
}

export type QrPollStatus = QrLoginStateStatus | 'success'

export interface QrPollResult extends AuthStatus {
  status: QrPollStatus
  message?: string
}

export interface PanNativePlugin {
  login(options: { passport: string; password: string }): Promise<AuthStatus>
  loginWithToken(options: { token: string }): Promise<AuthStatus>
  qrStart(): Promise<QrSession>
  qrPoll(options: { uniID: string }): Promise<QrPollResult>
  getAuthStatus(): Promise<AuthStatus>
  logout(): Promise<AuthStatus>
  listFiles(options: { parentId: string | null }): Promise<{ files: DriveItem[] }>
  searchFiles(options: { keyword: string }): Promise<{ files: DriveItem[] }>
  getUsage(): Promise<StorageUsage>
  downloadFile(options: { fileId: string; name: string }): Promise<DownloadedFile>
  playVideo(options: { fileId: string; name: string }): Promise<PlaybackResult>
  addListener(
    eventName: 'downloadProgress',
    listener: (progress: DownloadProgress) => void
  ): Promise<PluginListenerHandle> & PluginListenerHandle
}

export const PanNative = registerPlugin<PanNativePlugin>('PanNative')
