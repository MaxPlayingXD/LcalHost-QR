# LocalHost QR 2.0 — stable candidate

This branch is isolated from the stable release.

## Current implementation status

- Project detection: HTML/static, Node.js, Vite, React, Vue, Svelte, Next.js, and basic Python project manifests.
- Workspace importer: SAF folder copy into app-private storage with file-count and size limits.
- Runtime catalog: checks for app-private Node.js and Python executables.
- Process state: atomic persistent lifecycle snapshot.
- Existing embedded static HTTP/WebSocket/database server remains the only runtime currently integrated.

## Important limitation

Node.js and Python native runtimes are not bundled yet. Detection does not mean a project can be executed. The app must not label those runtimes as ready until their ARM64 binaries, shared libraries, package managers, and process supervision are integrated and tested on Android.

## Validation

GitHub Actions builds this candidate branch. A successful APK build validates compilation only; device runtime tests are still required.
