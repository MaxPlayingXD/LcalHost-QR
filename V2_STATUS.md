# LocalHost QR 2.0 — candidate

This branch is isolated from the stable release.

## Integrated runtime foundation

- Bundled Android ARM64 Node.js 26.13.0 executable, npm/Corepack JS tools, plus the paired Node native runtime.
- Bundled Android ARM64 CPython 3.14.10 executable, POSIX standard library, ensurepip/pip and CA bundle.
- Runtime assets are downloaded from pinned upstream release archives during CI and verified by SHA-256 before APK packaging.
- Project detection for static HTML, Node.js package scripts, Next.js, Vite, React/Vue/Svelte, TypeScript, basic Python, Flask and Django.
- Project import into app-private storage with file/depth/size limits.
- Foreground process service with install/start/stop, PID state, per-project console logs, LAN host/port environment, local URL/QR and WebView preview.
- Next.js receives a Babel fallback when no Babel configuration exists; Next.js 16+ is launched with Webpack instead of Turbopack.
- Existing static hosting, local SQLite/API and WebSocket features remain in the app.
- CI inspects the resulting APK to confirm that both runtimes and their tools were packaged.

## Runtime limits

- Runtime bundles target **arm64-v8a only**; 32-bit ARM and x86 devices are not included in this build.
- Vite/esbuild installs are repaired for Android (see docs/V2_NPM_INSTALL.md). Verified on a real device in 2.1.0: both a TypeScript project and a Vite project install and serve with the native esbuild binary. The esbuild-wasm fallback remains only as a last resort for devices that still block the repaired binary.
- Next.js has no Android native Turbopack binding; the manager attempts a Babel/Webpack fallback. Projects that force SWC/Turbopack or require unsupported native addons may still fail.
- FastAPI is detected but deliberately not auto-started because common FastAPI installs require pydantic-core native extensions. Flask, Django and pure-Python projects are the realistic embedded Python targets.
- Python packages that require compiling native C/Rust extensions on-device are not supported unless a compatible Android ARM64 wheel exists.
- Node packages relying on unsupported native addons or Linux/glibc binaries may fail on Android.
- Development servers use the device's LAN interface; Android battery restrictions, Wi-Fi isolation and firewall behavior may affect availability.
- HTTP/WebSocket remain unencrypted; use only on trusted local networks.

## Interface (2.2.0)

- Reusable right-side hamburger menu on every main screen (top-right button, slide-in panel, no external navigation dependency).
- Sections: Proyectos, Consolas, Base de datos (SQL Studio), Archivos, Editor de código, Espacio y consumo, Developer Center.
- SQL Studio: CodeEditorView in SQL mode with line numbers and keyword highlighting, template pills, query tabs, results grid with per-cell copy dialog and a red error panel.
- Code editor: line-number gutter, JS/TS/HTML/CSS/JSON/SQL/Python/Markdown highlighting, save with unsaved-changes guard, open via file explorer picker or create new.
- File explorer: root is the app's private files dir (workspaces per project), folder-first listing, create/delete/rename, pick mode returns a path to the editor.
- Espacio y consumo: recursive disk usage per folder/project (depth-capped), node_modules breakdown, live ProcessStateStore status, log cleanup.
- All screens remain programmatic Kotlin UI (no XML layouts), styled through LhrTheme.

## Validation status

A green GitHub Actions build plus APK-content checks validates compilation and payload packaging. A real-device smoke test is still required to certify Node/npm, Python/pip, framework startup, LAN access and stop/restart behavior.
