# 123Pan Android

`apps/mobile` 是 123Pan 的 Android 客户端，采用 **Capacitor + Vue 3 + Kotlin 原生层**：

- `src/`：移动端 Vue 3 + Vite UI（登录、文件列表、搜索、下载进度、播放入口）
- `android/`：Capacitor Android 工程与 Kotlin 原生实现
  - `PanNativePlugin.kt`：WebView 与原生层之间的 Capacitor 插件
  - `PanApi.kt`：123Pan 普通用户 API 的最小 Kotlin 客户端（OkHttp）
  - `TokenStore.kt`：Android Keystore 加密保存登录令牌
  - `PlayerActivity.kt`：Media3 ExoPlayer 全屏播放（HLS/MP4/MKV）
- `capacitor.config.ts`：应用 ID `com.ycna.pan123`，Web 资源目录 `dist`

## 开发

```bash
# 安装依赖（在仓库根目录）
pnpm install

# 构建 Web 资源
pnpm -C apps/mobile build

# 同步到 Android 工程
pnpm -C apps/mobile exec cap sync android

# 构建 Debug APK
pnpm -C apps/mobile android:build
```

APK 输出：`apps/mobile/android/app/build/outputs/apk/debug/app-debug.apk`

Android 构建需要：

- JDK 21
- Android SDK Platform 35、Build-Tools 35
- `ANDROID_HOME` 或 `ANDROID_SDK_ROOT` 指向 SDK

Gradle 仓库已优先配置阿里云镜像，未命中时回退 Google Maven / Maven Central。

## 原生能力

| 功能            | 实现                                                                         |
| --------------- | ---------------------------------------------------------------------------- |
| 登录 / 用户信息 | `PanApi.login()` → `login.123pan.com/api/user/sign_in`                       |
| 文件列表 / 搜索 | `GET /api/file/list/new`                                                     |
| 容量            | `GET /api/user/info`                                                         |
| 下载            | `getDownloadSource()` → Android `DownloadManager` 保存到系统 Downloads       |
| 下载进度        | DownloadManager 轮询 → `notifyListeners("downloadProgress")`                 |
| 视频播放        | `getDownloadSource()` → `PlayerActivity` + Media3 ExoPlayer + 512MB LRU 缓存 |
| 令牌存储        | `EncryptedSharedPreferences`（Android Keystore），不可用时回退私有偏好       |

## 当前范围

已完成：

- 账号密码登录、扫码登录（二维码生成 + 轮询）、Token 登录、登录态恢复、退出登录
- 根目录/文件夹浏览、全盘搜索、容量展示
- 文件下载 + 系统下载目录 + 实时进度
- 视频通过 Media3 流式播放
- 移动端文件列表 UI、返回键处理、安全区适配

后续可补：

- 分享、回收站、秒传、离线下载
- 上传（SAF + 断点续传 + WorkManager 前台服务）
- m3u8 转码接口对接（Open API 授权后）
- 下载任务持久化与后台服务

## 已做运行验证

- `assembleDebug` 构建通过，APK 使用 debug 签名
- Android 15 模拟器安装启动正常（测试后已关闭 QEMU）
- **真机 OPD2405（Android 16, arm64-v8a）安装启动正常**
- 密码登录请求到达 123Pan 服务端并正确展示服务端错误
- 扫码登录二维码生成与 `qrPoll` 轮询正常
- **真机使用真实账号 Token 登录成功：用户信息、容量、根目录列表、全盘搜索正常**
- **真机播放真实 123Pan 视频：`getDownloadSource()` → ExoPlayer，SurfaceView 稳定输出 30fps**
- 真实文件下载到系统 Downloads，文件大小与 MD5 均与云端 etag 一致
