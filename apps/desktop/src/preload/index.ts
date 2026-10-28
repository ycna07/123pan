import { contextBridge, ipcRenderer, webUtils } from 'electron'
import { electronAPI } from '@electron-toolkit/preload'
import type {
  AppSettings,
  AppSettingsState,
  AuthStatus,
  DriveItem,
  DownloadProgress,
  DownloadTask,
  MediaPreloadProgress,
  MpvDetection,
  QrLoginState,
  ShareRecord,
  StorageUsage,
  UploadProgress,
  UploadTask,
  VideoPlayResult
} from '@123pan/shared-types'

// Custom APIs for renderer
const api = {
  login: (credentials: { passport: string; password: string }): Promise<unknown> =>
    ipcRenderer.invoke('auth:login', credentials),
  loginWithCookie: (raw: string): Promise<unknown> => ipcRenderer.invoke('auth:login-cookie', raw),
  qrStart: (): Promise<{ qrUrl: string }> => ipcRenderer.invoke('auth:qr-start'),
  qrStop: (): Promise<void> => ipcRenderer.invoke('auth:qr-stop'),
  getAuthStatus: (): Promise<unknown> => ipcRenderer.invoke('auth:status'),
  switchAccount: (account: string): Promise<unknown> => ipcRenderer.invoke('auth:switch', account),
  logout: (): Promise<unknown> => ipcRenderer.invoke('auth:logout'),
  logoutAll: (): Promise<unknown> => ipcRenderer.invoke('auth:logout-all'),
  listFiles: (folderId: string | null): Promise<DriveItem[]> =>
    ipcRenderer.invoke('drive:list', folderId),
  searchFiles: (keyword: string): Promise<DriveItem[]> =>
    ipcRenderer.invoke('drive:search', keyword),
  folderSizes: (folderIds: string[]): Promise<Record<string, number>> =>
    ipcRenderer.invoke('drive:folder-sizes', folderIds),
  deleteFiles: (fileIds: string[]): Promise<string[]> =>
    ipcRenderer.invoke('drive:delete', fileIds),
  listTrashFiles: (): Promise<DriveItem[]> => ipcRenderer.invoke('drive:trash:list'),
  restoreFiles: (fileIds: string[]): Promise<string[]> =>
    ipcRenderer.invoke('drive:trash:restore', fileIds),
  deleteFilesForever: (fileIds: string[]): Promise<string[]> =>
    ipcRenderer.invoke('drive:trash:delete', fileIds),
  moveFiles: (fileIds: string[], targetFolderId: string | null): Promise<string[]> =>
    ipcRenderer.invoke('drive:move', fileIds, targetFolderId),
  copyFiles: (fileIds: string[], targetFolderId: string | null): Promise<string[]> =>
    ipcRenderer.invoke('drive:copy', fileIds, targetFolderId),
  getUsage: (): Promise<StorageUsage> => ipcRenderer.invoke('drive:usage'),
  createShare: (
    fileIds: string[],
    name: string,
    expire: 0 | 1 | 7 | 30,
    pwd?: string
  ): Promise<{ url: string; shareKey: string; sharePwd?: string }> =>
    ipcRenderer.invoke('share:create', fileIds, name, expire, pwd),
  copyText: (text: string): Promise<boolean> => ipcRenderer.invoke('clipboard:write', text),
  listShares: (params?: {
    next?: number | string
    searchData?: string
  }): Promise<{ next: number | null; shares: ShareRecord[] }> =>
    ipcRenderer.invoke('share:list', params),
  deleteShares: (shareIds: string[]): Promise<string[]> =>
    ipcRenderer.invoke('share:delete', shareIds),
  parseShare: (link: string, parentFolderId?: string | null): Promise<unknown> =>
    ipcRenderer.invoke('share:parse', link, parentFolderId),
  transferShare: (
    link: string,
    targetFolderId: string | null,
    parentFolderId?: string | null,
    fileIds?: string[]
  ): Promise<{ count: number }> =>
    ipcRenderer.invoke('share:transfer', link, targetFolderId, parentFolderId, fileIds),
  downloadShared: (link: string, fileId: string, name: string): Promise<unknown> =>
    ipcRenderer.invoke('share:download', link, fileId, name),
  getDownloadLink: (fileId: string): Promise<{ url: string }> =>
    ipcRenderer.invoke('drive:download-link', fileId),
  playVideo: (fileId: string, name: string): Promise<VideoPlayResult> =>
    ipcRenderer.invoke('player:play', fileId, name),
  cancelPreload: (taskId: string): Promise<boolean> =>
    ipcRenderer.invoke('player:preload-cancel', taskId),
  detectMpv: (): Promise<MpvDetection> => ipcRenderer.invoke('player:detect-mpv'),
  chooseMpvPath: (): Promise<string | null> => ipcRenderer.invoke('settings:choose-mpv'),
  onPreloadProgress: (callback: (progress: MediaPreloadProgress) => void): (() => void) => {
    const listener = (_event: unknown, progress: MediaPreloadProgress): void => callback(progress)
    ipcRenderer.on('player:preload-progress', listener)
    return () => ipcRenderer.removeListener('player:preload-progress', listener)
  },
  downloadFile: (fileId: string, name: string, savePath?: string): Promise<unknown> =>
    ipcRenderer.invoke('drive:download', fileId, name, savePath),
  copyDownloadLink: (fileId: string): Promise<string> =>
    ipcRenderer.invoke('drive:copy-link', fileId),
  onDownloadProgress: (callback: (progress: DownloadProgress) => void): (() => void) => {
    const listener = (_event: unknown, progress: DownloadProgress): void => callback(progress)
    ipcRenderer.on('drive:download-progress', listener)
    return () => ipcRenderer.removeListener('drive:download-progress', listener)
  },
  getSettings: (): Promise<AppSettingsState> => ipcRenderer.invoke('settings:get'),
  updateSettings: (patch: Partial<AppSettings>): Promise<AppSettingsState> =>
    ipcRenderer.invoke('settings:update', patch),
  chooseDownloadDir: (): Promise<string | null> =>
    ipcRenderer.invoke('settings:choose-download-dir'),
  downloadsList: (): Promise<DownloadTask[]> => ipcRenderer.invoke('drive:downloads:list'),
  cancelDownload: (id: string): Promise<boolean> => ipcRenderer.invoke('drive:download-cancel', id),
  resumeDownload: (id: string): Promise<unknown> => ipcRenderer.invoke('drive:download-resume', id),
  revealDownload: (id: string): Promise<boolean> =>
    ipcRenderer.invoke('drive:downloads:reveal', id),
  removeDownload: (id: string): Promise<boolean> => ipcRenderer.invoke('drive:download-remove', id),
  removeUpload: (id: string): Promise<boolean> => ipcRenderer.invoke('drive:upload-remove', id),
  onDownloadUpdated: (callback: (task: DownloadTask) => void): (() => void) => {
    const listener = (_event: unknown, task: DownloadTask): void => callback(task)
    ipcRenderer.on('drive:download-updated', listener)
    return () => ipcRenderer.removeListener('drive:download-updated', listener)
  },
  getPathForFile: (file: File): string => webUtils.getPathForFile(file),
  uploadFile: (filePath: string, parentFolderId: string | null): Promise<unknown> =>
    ipcRenderer.invoke('drive:upload', filePath, parentFolderId),
  createFolder: (parentFolderId: string | null, name: string): Promise<unknown> =>
    ipcRenderer.invoke('drive:mkdir', parentFolderId, name),
  createOfflineTask: (url: string, parentFolderId: string | null): Promise<unknown> =>
    ipcRenderer.invoke('drive:offline', url, parentFolderId),
  onUploadProgress: (callback: (progress: UploadProgress) => void): (() => void) => {
    const listener = (_event: unknown, progress: UploadProgress): void => callback(progress)
    ipcRenderer.on('drive:upload-progress', listener)
    return () => ipcRenderer.removeListener('drive:upload-progress', listener)
  },
  uploadsList: (): Promise<UploadTask[]> => ipcRenderer.invoke('drive:uploads:list'),
  cancelUpload: (id: string): Promise<boolean> => ipcRenderer.invoke('drive:upload-cancel', id),
  resumeUpload: (id: string): Promise<unknown> => ipcRenderer.invoke('drive:upload-resume', id),
  onUploadUpdated: (callback: (task: UploadTask) => void): (() => void) => {
    const listener = (_event: unknown, task: UploadTask): void => callback(task)
    ipcRenderer.on('drive:upload-updated', listener)
    return () => ipcRenderer.removeListener('drive:upload-updated', listener)
  },
  reuseSave: (parentFolderId: string | null, jsonText: string): Promise<unknown> =>
    ipcRenderer.invoke('drive:reuse-save', parentFolderId, jsonText),
  exportReuse: (fileIds: string[]): Promise<unknown> =>
    ipcRenderer.invoke('drive:export-reuse', fileIds),
  onReuseProgress: (
    callback: (progress: { done: number; total: number; current: string; ok: boolean }) => void
  ): (() => void) => {
    const listener = (_event: unknown, progress): void => callback(progress)
    ipcRenderer.on('drive:reuse-progress', listener)
    return () => ipcRenderer.removeListener('drive:reuse-progress', listener)
  },
  onLoginSuccess: (callback: (status: AuthStatus) => void): (() => void) => {
    const listener = (_event: unknown, status: AuthStatus): void => callback(status)
    ipcRenderer.on('auth:login-success', listener)
    return () => ipcRenderer.removeListener('auth:login-success', listener)
  },
  onQrStatus: (callback: (state: QrLoginState) => void): (() => void) => {
    const listener = (_event: unknown, state: QrLoginState): void => callback(state)
    ipcRenderer.on('auth:qr-status', listener)
    return () => ipcRenderer.removeListener('auth:qr-status', listener)
  }
}

// Use `contextBridge` APIs to expose Electron APIs to
// renderer only if context isolation is enabled, otherwise
// just add to the DOM global.
if (process.contextIsolated) {
  try {
    contextBridge.exposeInMainWorld('electron', electronAPI)
    contextBridge.exposeInMainWorld('api', api)
  } catch (error) {
    console.error(error)
  }
} else {
  // @ts-ignore (define in dts)
  window.electron = electronAPI
  // @ts-ignore (define in dts)
  window.api = api
}
