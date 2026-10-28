export interface AppVersions {
  electron?: string
  chrome?: string
  node?: string
}

export type DriveFileType = 'folder' | 'doc' | 'image' | 'video' | 'audio' | 'archive' | 'other'

export interface DriveItem {
  id: string
  name: string
  type: DriveFileType
  parentId: string | null
  size: number
  updatedAt: string
  starred?: boolean
}

export interface StorageUsage {
  used: number
  permanent: number
  temp: number
}

export interface DownloadProgress {
  id: string
  fileId: string
  name: string
  received: number
  total: number
}

export interface UploadProgress {
  name: string
  received: number
  total: number
}

export type UploadTaskStatus = 'uploading' | 'completed' | 'failed' | 'canceled'

export interface UploadTask {
  id: string
  name: string
  path: string
  size: number
  received: number
  status: UploadTaskStatus
  error?: string
  /** 存在可续传的上传会话 */
  resumable?: boolean
  startedAt: number
  finishedAt?: number
}

export interface ReuseExportResult {
  count: number
  skipped: number
  bytes: number
  json: string
}

export interface ShareRecord {
  id: string
  name: string
  key: string
  url: string
  pwd: string
  expired: boolean
  expireAt: string
  createdAt: string
  previewCount: number
  downloadCount: number
  saveCount: number
}

export type DownloadTaskStatus = 'downloading' | 'completed' | 'failed' | 'canceled'

export interface DownloadTask {
  id: string
  fileId: string
  name: string
  path: string
  size: number
  received: number
  status: DownloadTaskStatus
  error?: string
  /** 存在可续传的分片状态（取消/失败后可继续下载） */
  resumable?: boolean
  startedAt: number
  finishedAt?: number
}

export interface AppSettings {
  /** 默认下载目录；null 时使用系统下载目录 */
  downloadDir: string | null
  /** 每次下载询问保存位置 */
  askWhereToSave: boolean
  /** 下载线程数（并发连接数，1-8） */
  downloadThreads: number
  /** mpv 可执行文件路径；null 时自动检测 */
  mpvPath: string | null
}

/** mpv 检测结果 */
export interface MpvDetection {
  /** 实际可用的 mpv 路径；不存在时为 null（settings 来源时保留用户填写的路径） */
  path: string | null
  available: boolean
  /** settings = 用户指定；auto = PATH 或常见安装位置 */
  source: 'settings' | 'auto' | null
}

/** 视频播放方式：stream = 直接流式播放；preload = 预载后播放；cache = 命中预载缓存 */
export type VideoPlayMode = 'stream' | 'preload' | 'cache'

/** 不可流式播放的原因 */
export type VideoStreamBlockReason = 'no-range' | 'moov-at-end' | 'probe-failed'

export interface VideoPlayResult {
  mode: VideoPlayMode
  /** 预载任务 id（mode 为 preload 时提供） */
  taskId?: string
  /** 不可流式播放的原因（mode 为 preload 时提供） */
  reason?: VideoStreamBlockReason
}

export type MediaPreloadStatus = 'downloading' | 'ready' | 'failed' | 'canceled'

/** 预载进度（主进程 → 渲染层广播） */
export interface MediaPreloadProgress {
  taskId: string
  fileId: string
  name: string
  received: number
  total: number
  status: MediaPreloadStatus
  error?: string
}

/** 设置状态：在持久化设置之外附带只读的系统信息 */
export interface AppSettingsState extends AppSettings {
  /** 系统默认下载目录（只读，用于展示） */
  systemDownloadDir: string
}
