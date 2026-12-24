# LocalHost QR

Android app to host a selected website folder over the local network, detect local IPv4 addresses, preview the site, and create QR codes for either the hosted site or a custom URL.

## What's new in 2.2.0 (v2 stable line)
- Complete interface redesign around a hamburger menu in the top-right corner: Proyectos, Consolas, Base de datos, Archivos, Editor de código, Espacio y consumo and Developer Center are one tap away from every screen.
- New SQL Studio (Supabase-style): paste SQL, tap EJECUTAR, see the results grid — with syntax highlighting, template pills, query tabs and a red error panel. API tokens, users and project storage keep working as before.
- New built-in code editor: open any project file with line numbers and syntax highlighting (JS/TS, HTML, CSS, JSON, SQL, Python, Markdown), edit and save it on the device.
- New local file explorer for the app's private storage (workspaces per project): create/rename/delete files and folders and open files directly in the editor.
- New Espacio y consumo screen: per-project and per-folder disk usage with bars (including node_modules), live runtime process status and console log cleanup.
- New Consolas screen: every project's runtime status at a glance with one-tap access to its live console.

## What's new in 2.1.0 (v2 stable line)
- `npm install` no longer fails with exit code 1 on esbuild postinstall: resilient `--ignore-scripts` retry plus a dedicated Android repair that guarantees `@esbuild/android-arm64` and wires `ESBUILD_BINARY_PATH` into every esbuild copy. See [docs/V2_NPM_INSTALL.md](docs/V2_NPM_INSTALL.md).
- `npm run <script>` now resolves simple scripts without a shell (`vite`, `next`, `node file.ts`…), so projects start even where Android blocks `execve` from app data; Vite/Next get the project port and `0.0.0.0` host injected so the QR matches the real server.
- `NpmBinShebangPatcher` is now actually invoked after every dependency install.
- Complete interface redesign: project-centric cards, light-on-dark text everywhere (no more black text on bright green), dark dialogs, styled project spinner and colored status pills.

## Features
- Pick a website folder with Android's system folder picker.
- Start and stop an embedded HTTP server.
- Detect IPv4 addresses assigned to the phone.
- Generate a QR code for the local site or any custom URL.
- Keep the server running with a foreground notification and stop it directly from that notification.
- Bound incoming connections and requests to protect the phone from overload.

## Local databases and HTTP API (1.5.0)
- Every project can have its own private SQLite database stored on the phone.
- Open **Database & API Manager** in the app for the SQL editor, table explorer, API tokens, storage manager, users and statistics.
- The built-in HTTP API is available under `/__api/v1` on the project's local server.
- Projects are isolated: each project has its own database and API tokens.
- The API supports user registration/login sessions, table reads/inserts/updates/deletes, project file storage, runtime statistics and SQL access with the local administrator token.
- See [Database and API guide](docs/DATABASE_API.md) and [JavaScript example](examples/localhostqr-api.js).

## Security and privacy
- Project databases, passwords, sessions and API tokens stay in the app's private storage; Android cloud backup is disabled for this app.
- HTTP requests have bounded headers, body size and read timeouts; excess connections receive `503` instead of creating unlimited threads.
- WebSocket connections require a valid user session from the same project; frames are size-limited and checked for client masking.
- The local server uses plain HTTP/WS, not HTTPS/WSS. Anyone with network access to the phone's port can load public website files. Use trusted networks only; never expose it directly to the public internet or send sensitive data over an untrusted network.

## Build
Pushes to main and manual workflow runs build a debug APK. Download it from **Actions → Android APK → Artifacts**.

## Network limitations
The phone and client devices must be on the same network and that network must allow device-to-device connections. Some Android hotspot implementations isolate connected clients or block access to the hotspot host; an app cannot bypass those restrictions. The address list shows addresses assigned to the phone, but not every address is necessarily reachable by other devices.


## LocalHost QR 2.0 Alpha 01 — Developer Center foundation
- Adds an in-app Developer Center for project overview, runtime availability, current server process state, and device resource information.
- Adds an internal runtime catalog. The embedded static HTTP server is available; Node.js and Python are reported as not installed until compatible runtimes are bundled by a later release.
- Records the lifecycle of the existing HTTP server (starting, running, stopped, failed) for the process dashboard.
- The new screen is part of the Android APK. It does not require Termux, a browser-based administration panel, or an external service.
- Node.js/npm/TypeScript, Next.js SSR, and Python execution are not included in this alpha. They require compatible ARM64 runtime packages and separate integration/testing before being advertised as supported.
