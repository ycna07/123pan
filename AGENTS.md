# AGENTS.md

Electron + Vue 3 + TypeScript desktop app (123pan client) built with electron-vite. pnpm-workspace monorepo: Electron app at `apps/desktop`, shared packages under `packages/` (the SDK's git history was merged in from a standalone repo via git filter-repo — `git log -- packages/` shows it).

## Session workflow (user constraints)

- 编码前确保 LSP 可用（先跑 `pnpm typecheck` 确认工具链正常再改代码）。
- 搜索代码优先使用 ast-grep（`sg`），而不是纯文本 grep。

## Verify changes

No test framework exists. Verify from the repo root with:

```
pnpm lint          # eslint --cache .
pnpm typecheck     # delegates to apps/desktop (typecheck:node = tsc, then typecheck:web = vue-tsc)
```

Run both before considering work done; `pnpm build` runs typecheck first, so a broken typecheck blocks builds.

## Architecture

Workspace members: `apps/*`, `packages/*`, `packages/123pan-api-sdk/packages/*` (SDK inner modules).

- `apps/desktop` — the electron-vite app (`@123pan/desktop`): `src/main` + `src/preload` → `tsconfig.node.json` (plain `tsc`); `src/renderer` → `tsconfig.web.json` (`vue-tsc`; `.vue` files are invisible to plain tsc). Renderer alias `@renderer/*` → `src/renderer/src/*`. electron-builder config + `build/` + `resources/` live here; build output is `apps/desktop/out/` (gitignored).
- `apps/mobile` — Capacitor Android app (`@123pan/mobile`): `src/` Vue 3 + Vite UI, `android/` Kotlin bridge (`PanNativePlugin`), `PanApi` (OkHttp), `TokenStore` (Keystore), `PlayerActivity` (Media3 ExoPlayer). `pnpm android:apk` builds the debug APK; Android build needs JDK 21 + SDK 35 and is independent from the desktop typecheck/lint.
- `packages/123pan-api-sdk` — import as `@123pan/api-sdk` (`workspace:*` dep of the app); ESM via `dist/index.esm.js`, CJS via `dist/index.cjs`.
- `packages/ui-components` (`@123pan/ui`), `packages/shared-types` (`@123pan/shared-types`) — shared packages export **source files** directly (`exports: "./src/index.ts"`, no build step); the app's vite/vue-tsc consume them as workspace links.

### Auth flow

- Main process owns the SDK (`src/main/auth.ts`): `auth:login` (passport+password → `sdk.getTokenInfo()`), `auth:login-cookie` (JWT scan over pasted cookie/token, validated via `user.getUserInfo()`), `auth:open-qr` (embedded BrowserWindow on `www.123pan.com/login/`, polls cookies+localStorage for 123pan JWTs — 123pan's QR API itself is undocumented, hence the embedded official page), `auth:status`, `auth:logout`. `auth:login-success` is broadcast to all windows.
- Token + profile (account/nickname/avatar) persist to `userData/auth-token.json`; token encrypted via Electron `safeStorage` (plaintext fallback when the keyring is unavailable). Restored on startup as direct `token` (expired tokens discarded). The SDK's own plaintext file cache is disabled (`cacheConfig: { enabled: false }`) — don't re-enable it.
- Renderer consumes auth only through `window.api` (typed in `src/preload/index.d.ts`); `App.vue` gates the drive UI on the auth status; LoginForm has password/cookie/QR tabs.

### Renderer UI stack (Nuxt UI v4)

- `@nuxt/ui` + Tailwind v4. The `ui()` plugin in `electron.vite.config.ts` **includes `@tailwindcss/vite`** — don't add it separately. `main.ts` must `app.use(ui)` from `@nuxt/ui/vue-plugin`; CSS entry is `@import 'tailwindcss'; @import '@nuxt/ui';`.
- `vue-router` is installed only because Nuxt UI's runtime Link overrides import it; the app itself has no routes yet.
- `U*` components and Nuxt UI composables are auto-imported by the plugin. Generated `components.d.ts` / `auto-imports.d.ts` land in `apps/desktop/src/renderer/` (covered by `tsconfig.web.json` via `src/renderer/*.d.ts`) and are committed — regenerate by running any vite dev/build.
- Icons come from installed `@iconify-json/*` collections and are client-bundled; add the collection package when using a new icon prefix. Fonts are disabled by the plugin in vite mode (no network fetch). Renderer CSP in `index.html` is `default-src 'self'` — works because icons are bundled; keep it that way.

### SDK package (`packages/123pan-api-sdk`)

- Keeps its own toolchain (rolldown build, vitest, eslint 8); root eslint/prettier ignore this subtree — don't run root formatters over it. Tests: `pnpm --filter @123pan/api-sdk test`（vitest）；真实接口冒烟用 `P123_LIVE_TEST=1` 门控。
- Inner `@123pan/*` modules are declared as `workspace:*` deps of the SDK root.
- `dist/` is gitignored but required at runtime: electron-vite externalizes main-process deps by default, so the packaged/dev app does a real `require('@123pan/api-sdk')`. Run `pnpm build:sdk` after a fresh clone or clean checkout.
- SDK package has `"type": "module"`; build via `rolldown -c`（`rolldown.config.ts`），d.ts 由 `scripts/normalize-dts.mjs` 归位；CJS outputs must keep the `.cjs` extension and stay in sync with the `exports` map, otherwise `require()` silently returns an empty namespace (Node ≥ 22.12 require(esm)).

## Gotchas

- `apps/desktop/package.json` runs `postinstall: electron-builder install-app-deps` — needed for native deps; don't bypass.
- `.npmrc` (repo root) points Electron/electron-builder binaries at npmmirror mirrors; installs fail offline or if mirrors are unreachable.
- `pnpm-workspace.yaml` sets `shamefullyHoist: true` and `allowBuilds` for electron/esbuild/vue-demi — keep when touching install config.
- ESLint enforces `vue/block-lang`: every SFC `<script>` block must have `lang="ts"`.
- Prettier: no semicolons, single quotes, width 100, no trailing commas.
- Package under `apps/desktop/electron-builder.yml` uses hardcoded `123pan-` in `artifactName` (the package name is scoped, `${name}` would leak `@123pan/desktop` into filenames).
- Root `pnpm dev|build|start|build:win|mac|linux` are thin delegates to `pnpm -C apps/desktop …`; run electron-vite/electron-builder commands from `apps/desktop` (config paths are relative to it).
