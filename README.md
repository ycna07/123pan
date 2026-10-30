# 123pan

An Electron application with Vue and TypeScript

## Recommended IDE Setup

- [VSCode](https://code.visualstudio.com/) + [ESLint](https://marketplace.visualstudio.com/items?itemName=dbaeumer.vscode-eslint) + [Prettier](https://marketplace.visualstudio.com/items?itemName=esbenp.prettier-vscode) + [Volar](https://marketplace.visualstudio.com/items?itemName=Vue.volar)

## Project Setup

### Install

```bash
$ pnpm install
```

### Development

```bash
$ pnpm dev
```

### Build

```bash
# For windows
$ pnpm build:win

# For macOS
$ pnpm build:mac

# For Linux
$ pnpm build:linux
```

## Android

Android 客户端位于 `apps/mobile`（Capacitor + Vue 3 + Kotlin），独立于 Electron 桌面端。

```bash
# 构建 Debug APK（需要 JDK 21 与 Android SDK 35）
$ pnpm android:apk
```

产物：`apps/mobile/android/app/build/outputs/apk/debug/app-debug.apk`

详见 [apps/mobile/README.md](apps/mobile/README.md)。
