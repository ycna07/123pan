import { spawn } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { accessSync, constants, mkdirSync, renameSync, rmSync, statSync } from 'node:fs'
import { open } from 'node:fs/promises'
import { delimiter, dirname, extname, join } from 'node:path'
import { app, BrowserWindow, ipcMain } from 'electron'
import type {
  MediaPreloadProgress,
  MpvDetection,
  VideoPlayResult,
  VideoStreamBlockReason
} from '@123pan/shared-types'
import { getSdk } from './auth'
import { getSettings } from './settings'

const PROBE_TIMEOUT_MS = 20_000
/** 探测 MP4 moov 位置时最多读取的头部字节数 */
const MP4_PROBE_BYTES = 2 * 1024 * 1024
const MP4_EXTENSIONS = new Set(['.mp4', '.m4v', '.mov', '.3gp', '.qt'])

const MIN_CHUNK_SIZE = 1024 * 1024
const MAX_CHUNK_SIZE = 8 * 1024 * 1024
const MAX_THREADS = 8
const MAX_CHUNK_RETRIES = 3
const PROGRESS_INTERVAL_MS = 300

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

// ---------- mpv 定位 ----------

function isExecutableFile(path: string): boolean {
  try {
    if (!statSync(path).isFile()) return false
    if (process.platform !== 'win32') accessSync(path, constants.X_OK)
    return true
  } catch {
    return false
  }
}

function searchExecutableInPath(command: string): string | null {
  const dirs = (process.env.PATH ?? '').split(delimiter)
  const extensions =
    process.platform === 'win32'
      ? (process.env.PATHEXT ?? '.EXE;.CMD;.BAT;.COM').split(';').filter(Boolean)
      : ['']
  for (const dir of dirs) {
    if (!dir) continue
    for (const extension of extensions) {
      const candidate = join(dir, `${command}${extension}`)
      if (isExecutableFile(candidate)) return candidate
    }
  }
  return null
}

function autoMpvCandidates(): string[] {
  if (process.platform === 'win32') {
    return [
      process.env.PROGRAMFILES ? join(process.env.PROGRAMFILES, 'mpv', 'mpv.exe') : '',
      process.env['PROGRAMFILES(X86)']
        ? join(process.env['PROGRAMFILES(X86)'], 'mpv', 'mpv.exe')
        : '',
      process.env.LOCALAPPDATA ? join(process.env.LOCALAPPDATA, 'Programs', 'mpv', 'mpv.exe') : '',
      process.env.USERPROFILE
        ? join(process.env.USERPROFILE, 'scoop', 'apps', 'mpv', 'current', 'mpv.exe')
        : ''
    ].filter(Boolean)
  }
  if (process.platform === 'darwin') {
    return [
      '/opt/homebrew/bin/mpv',
      '/usr/local/bin/mpv',
      '/Applications/mpv.app/Contents/MacOS/mpv',
      '/usr/bin/mpv'
    ]
  }
  return [
    '/usr/bin/mpv',
    '/usr/local/bin/mpv',
    '/snap/bin/mpv',
    '/var/lib/flatpak/exports/bin/io.mpv.Mpv'
  ]
}

/** 解析当前可用的 mpv：优先用户指定路径，其次 PATH，最后常见安装位置 */
export function detectMpv(): MpvDetection {
  const configured = getSettings().mpvPath
  if (configured) {
    return {
      path: configured,
      available: isExecutableFile(configured),
      source: 'settings'
    }
  }
  const inPath = searchExecutableInPath('mpv')
  if (inPath) return { path: inPath, available: true, source: 'auto' }
  for (const candidate of autoMpvCandidates()) {
    if (isExecutableFile(candidate)) return { path: candidate, available: true, source: 'auto' }
  }
  return { path: null, available: false, source: null }
}

function resolveMpvPath(): string {
  const mpv = detectMpv()
  if (mpv.available && mpv.path) return mpv.path
  if (mpv.source === 'settings') {
    throw new Error(
      `指定的 mpv 路径不可用：${mpv.path ?? ''}，请在「传输管理 → 播放设置」中重新选择`
    )
  }
  throw new Error('未找到 mpv，请先安装 mpv，或在「传输管理 → 播放设置」中指定可执行文件路径')
}

async function launchMpv(
  mpvPath: string,
  source: { url?: string; path?: string; title: string }
): Promise<void> {
  const args = [
    '--force-window=yes',
    `--title=${source.title}`,
    `--force-media-title=${source.title}`
  ]
  if (source.url) args.push('--cache=yes', '--network-timeout=30')
  args.push(source.url ?? source.path ?? '')
  await new Promise<void>((resolve, reject) => {
    const child = spawn(mpvPath, args, {
      detached: true,
      stdio: 'ignore',
      windowsHide: true
    })
    child.once('spawn', () => {
      child.unref()
      resolve()
    })
    child.once('error', reject)
  })
}

// ---------- 流式播放探测 ----------

interface StreamProbe {
  size: number
  range: boolean
}

interface PlaybackProbe extends StreamProbe {
  streamable: boolean
  reason?: VideoStreamBlockReason
}

async function probeStream(url: string): Promise<StreamProbe | null> {
  let headSize = 0
  try {
    const head = await fetch(url, {
      method: 'HEAD',
      redirect: 'follow',
      signal: AbortSignal.timeout(PROBE_TIMEOUT_MS)
    })
    if (head.ok) {
      headSize = Number(head.headers.get('content-length') ?? 0)
      if (head.headers.get('accept-ranges') === 'bytes' && headSize > 0) {
        return { size: headSize, range: true }
      }
    }
  } catch {
    /* 某些直链不支持 HEAD，改用 Range GET 探测 */
  }

  try {
    const probe = await fetch(url, {
      headers: { Range: 'bytes=0-0' },
      signal: AbortSignal.timeout(PROBE_TIMEOUT_MS)
    })
    if (probe.status === 206) {
      const total = Number(
        /bytes \d+-\d+\/(\d+)/.exec(probe.headers.get('content-range') ?? '')?.[1] ?? 0
      )
      return { size: total || headSize, range: true }
    }
    if (probe.ok) {
      return {
        size: Number(probe.headers.get('content-length') ?? 0) || headSize,
        range: false
      }
    }
  } catch {
    /* 交给调用方按“预载”处理 */
  }
  return null
}

/**
 * 扫描 MP4 顶层 box 顺序：moov 在 mdat 之前才适合边下边播；
 * moov 位于文件尾部时（非 faststart）需要先完整下载。
 */
function scanMp4Boxes(buffer: Buffer): 'faststart' | 'moov-at-end' | 'unknown' {
  let offset = 0
  while (offset + 8 <= buffer.length) {
    let size = buffer.readUInt32BE(offset)
    const type = buffer.toString('latin1', offset + 4, offset + 8)
    let headerSize = 8
    if (size === 1) {
      if (offset + 16 > buffer.length) return 'unknown'
      const large = buffer.readBigUInt64BE(offset + 8)
      if (large > BigInt(Number.MAX_SAFE_INTEGER)) return 'unknown'
      size = Number(large)
      headerSize = 16
    } else if (size === 0) {
      size = buffer.length - offset
    }
    if (!/^[\x20-\x7e]{4}$/.test(type)) return 'unknown'
    if (type === 'moov') return 'faststart'
    if (type === 'mdat') return 'moov-at-end'
    if (size < headerSize) return 'unknown'
    // box 越过探测窗口：说明 moov/mdat 还没出现，按可流式播放处理
    if (offset + size > buffer.length) return 'unknown'
    offset += size
  }
  return 'unknown'
}

async function scanMp4Layout(url: string): Promise<'faststart' | 'moov-at-end' | 'unknown'> {
  try {
    const response = await fetch(url, {
      headers: { Range: `bytes=0-${MP4_PROBE_BYTES - 1}` },
      signal: AbortSignal.timeout(PROBE_TIMEOUT_MS)
    })
    // 只接受 206，避免服务器忽略 Range 时把整个视频读进内存
    if (response.status !== 206) {
      await response.body?.cancel().catch(() => undefined)
      return 'unknown'
    }
    return scanMp4Boxes(Buffer.from(await response.arrayBuffer()))
  } catch {
    return 'unknown'
  }
}

async function probePlayback(url: string, name: string): Promise<PlaybackProbe> {
  const probe = await probeStream(url)
  if (!probe) {
    return { size: 0, range: false, streamable: false, reason: 'probe-failed' }
  }
  if (!probe.range) {
    return { ...probe, streamable: false, reason: 'no-range' }
  }
  if (MP4_EXTENSIONS.has(extname(name).toLowerCase())) {
    const layout = await scanMp4Layout(url)
    if (layout === 'moov-at-end') {
      return { ...probe, streamable: false, reason: 'moov-at-end' }
    }
  }
  return { ...probe, streamable: true }
}

// ---------- 预载缓存 ----------

interface PreloadTask {
  taskId: string
  fileId: string
  name: string
  url: string
  size: number
  range: boolean
  path: string
  partPath: string
  received: number
  status: MediaPreloadProgress['status']
  error?: string
  controller: AbortController
}

const preloadTasks = new Map<string, PreloadTask>()
const preloadsByFileId = new Map<string, PreloadTask>()

function broadcast(channel: string, payload: unknown): void {
  for (const win of BrowserWindow.getAllWindows()) {
    win.webContents.send(channel, payload)
  }
}

function emitPreload(task: PreloadTask): void {
  const progress: MediaPreloadProgress = {
    taskId: task.taskId,
    fileId: task.fileId,
    name: task.name,
    received: task.received,
    total: task.size,
    status: task.status,
    ...(task.error ? { error: task.error } : {})
  }
  broadcast('player:preload-progress', progress)
}

function mediaCacheDir(): string {
  return join(app.getPath('userData'), 'media-cache')
}

function sanitizeFileName(name: string): string {
  let cleaned = ''
  for (const char of name) {
    const code = char.codePointAt(0) ?? 0
    cleaned += code < 32 || '<>:"/\\|?*'.includes(char) ? '_' : char
  }
  return cleaned.replace(/[. ]+$/g, '').slice(0, 120) || 'video'
}

function cachePath(fileId: string, name: string): string {
  return join(mediaCacheDir(), `${fileId}-${sanitizeFileName(name)}`)
}

function isCompleteCache(path: string, expectedSize: number): boolean {
  try {
    const stat = statSync(path)
    if (!stat.isFile() || stat.size === 0) return false
    return expectedSize <= 0 || stat.size === expectedSize
  } catch {
    return false
  }
}

class RangeUnsupportedError extends Error {}

async function downloadWhole(task: PreloadTask, report: () => void): Promise<void> {
  const response = await fetch(task.url, { signal: task.controller.signal })
  if (!response.ok || !response.body) {
    throw new Error(`预载失败：HTTP ${response.status}`)
  }
  if (!task.size) task.size = Number(response.headers.get('content-length') ?? 0)
  const handle = await open(task.partPath, 'w')
  try {
    let position = 0
    for await (const chunk of response.body) {
      const buffer = Buffer.from(chunk)
      await handle.write(buffer, 0, buffer.length, position)
      position += buffer.length
      task.received = position
      report()
    }
  } finally {
    await handle.close()
  }
}

async function downloadRange(
  task: PreloadTask,
  handle: Awaited<ReturnType<typeof open>>,
  start: number,
  end: number
): Promise<void> {
  for (let attempt = 0; ; attempt++) {
    try {
      const response = await fetch(task.url, {
        headers: { Range: `bytes=${start}-${end}` },
        signal: task.controller.signal
      })
      if (response.status === 200) {
        await response.body?.cancel().catch(() => undefined)
        throw new RangeUnsupportedError('服务器忽略了 Range 请求')
      }
      if (response.status !== 206) {
        throw new Error(`分片请求失败：HTTP ${response.status}`)
      }
      const buffer = Buffer.from(await response.arrayBuffer())
      if (buffer.length !== end - start + 1) {
        throw new Error(`分片长度不符（期望 ${end - start + 1}，实际 ${buffer.length}）`)
      }
      await handle.write(buffer, 0, buffer.length, start)
      return
    } catch (error) {
      if (error instanceof RangeUnsupportedError) throw error
      if (task.controller.signal.aborted) throw error
      if (attempt >= MAX_CHUNK_RETRIES) throw error
      await sleep(300 * (attempt + 1))
    }
  }
}

async function downloadSegmented(task: PreloadTask, report: () => void): Promise<void> {
  const threads = Math.max(1, Math.min(MAX_THREADS, getSettings().downloadThreads || 4))
  const chunkSize = Math.max(
    MIN_CHUNK_SIZE,
    Math.min(MAX_CHUNK_SIZE, Math.ceil(task.size / (threads * 4)))
  )
  const totalChunks = Math.ceil(task.size / chunkSize)
  const handle = await open(task.partPath, 'w')
  let cursor = 0
  let stopped = false
  let failure: unknown = null
  try {
    const worker = async (): Promise<void> => {
      for (;;) {
        if (stopped) return
        const index = cursor++
        if (index >= totalChunks) return
        const start = index * chunkSize
        const end = Math.min(task.size, start + chunkSize) - 1
        try {
          await downloadRange(task, handle, start, end)
        } catch (error) {
          if (!failure) failure = error
          stopped = true
          return
        }
        task.received += end - start + 1
        report()
      }
    }
    await Promise.all(Array.from({ length: Math.min(threads, totalChunks) }, () => worker()))
  } finally {
    await handle.close()
  }
  if (failure) throw failure
}

async function runPreload(task: PreloadTask, mpvPath: string): Promise<void> {
  mkdirSync(dirname(task.path), { recursive: true })
  rmSync(task.partPath, { force: true })
  let lastEmit = 0
  const report = (): void => {
    const now = Date.now()
    if (now - lastEmit >= PROGRESS_INTERVAL_MS) {
      lastEmit = now
      emitPreload(task)
    }
  }
  emitPreload(task)

  try {
    if (task.range && task.size > MIN_CHUNK_SIZE * 2) {
      try {
        await downloadSegmented(task, report)
      } catch (error) {
        if (!(error instanceof RangeUnsupportedError)) throw error
        // 探测阶段声称支持 Range，实际却返回 200：退化为单连接顺序下载
        rmSync(task.partPath, { force: true })
        task.received = 0
        await downloadWhole(task, report)
      }
    } else {
      await downloadWhole(task, report)
    }

    renameSync(task.partPath, task.path)
    task.received = task.size || task.received
    task.status = 'ready'
    emitPreload(task)

    try {
      await launchMpv(mpvPath, { path: task.path, title: task.name })
    } catch (error) {
      task.status = 'failed'
      task.error = `预载完成，但启动 mpv 失败：${String((error as Error).message || error)}`
      emitPreload(task)
    }
  } catch (error) {
    if (task.controller.signal.aborted) {
      task.status = 'canceled'
      delete task.error
    } else {
      task.status = 'failed'
      task.error = String((error as Error).message || error)
    }
    rmSync(task.partPath, { force: true })
    emitPreload(task)
  } finally {
    preloadsByFileId.delete(task.fileId)
    preloadTasks.delete(task.taskId)
  }
}

function cancelPreload(taskId: string): boolean {
  const task = preloadTasks.get(taskId)
  if (!task || task.status !== 'downloading') return false
  task.controller.abort()
  return true
}

// ---------- 对外接口 ----------

async function playVideo(fileId: string, name: string): Promise<VideoPlayResult> {
  const sdk = getSdk()
  if (!sdk) throw new Error('未登录或登录已过期，请重新登录')
  const mpvPath = resolveMpvPath()

  const safeName = name.split(/[\\/]/).pop() || 'video'
  const info = await sdk.file.getDownloadInfo({ fileId })
  const url = info.data.downloadUrl
  const probe = await probePlayback(url, safeName)

  if (probe.streamable) {
    await launchMpv(mpvPath, { url, title: safeName })
    return { mode: 'stream' }
  }

  const cached = cachePath(fileId, safeName)
  if (isCompleteCache(cached, probe.size)) {
    await launchMpv(mpvPath, { path: cached, title: safeName })
    return { mode: 'cache' }
  }
  // 缓存大小与远端不一致（文件名相同但内容已变化）时丢弃旧缓存
  if (probe.size > 0) rmSync(cached, { force: true })

  const active = preloadsByFileId.get(fileId)
  if (active) {
    return { mode: 'preload', taskId: active.taskId, reason: probe.reason }
  }

  const task: PreloadTask = {
    taskId: randomUUID(),
    fileId,
    name: safeName,
    url,
    size: probe.size,
    range: probe.range,
    path: cached,
    partPath: `${cached}.part`,
    received: 0,
    status: 'downloading',
    controller: new AbortController()
  }
  preloadTasks.set(task.taskId, task)
  preloadsByFileId.set(fileId, task)
  void runPreload(task, mpvPath)
  return { mode: 'preload', taskId: task.taskId, reason: probe.reason }
}

export function registerPlayerHandlers(): void {
  ipcMain.handle('player:detect-mpv', () => detectMpv())
  ipcMain.handle('player:play', (_event, fileId: string, name: string) => playVideo(fileId, name))
  ipcMain.handle('player:preload-cancel', (_event, taskId: string) => cancelPreload(taskId))
}
