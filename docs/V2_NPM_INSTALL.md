# LocalHost QR 2.1 · Diagnóstico y solución del fallo de `npm install` (esbuild, código 1)

## Síntoma

Al ejecutar cualquier proyecto Node.js con dependencias nativas —por ejemplo un
proyecto Vite (`npm run dev`)— la instalación de dependencias moría así:

```
$ npm install
npm error code 1
npm error path /data/data/com.localhostqr/files/workspaces/.../node_modules/esbuild
npm error command failed
npm error command /system/bin/sh -c node install.js
npm error A complete log of this run can be found in: .../npm/_logs/...-debug-0.log
npm install terminó con código 1.
```

El panel marcaba el proyecto como `FAILED`:
«La instalación de dependencias terminó con código 1.»

## Causa raíz

1. El proyecto depende de **esbuild** (vite, tsup, etc.). El paquete `esbuild`
   instala un script postinstall, `install.js`, que localiza el binario de la
   plataforma (`@esbuild/android-arm64` en Android ARM64) y **lo valida
   ejecutándolo** con `child_process.execFileSync(binary, ["--version"])`.
2. Android moderno (apps con `targetSdk ≥ 29` en Android 10+) **bloquea
   `execve` de binarios dentro de los directorios de datos de la app**
   (política W^X). Esta APK ya lo documentaba en `app/build.gradle.kts`
   («Android blocks exec from ordinary app-writable data directories»): por eso
   los runtimes van como `libnode_cli.so` dentro de `nativeLibraryDir`, la única
   ubicación ejecutable.
3. La validación del postinstall muere con `EACCES`, el script sale con código 1
   y npm reporta la instalación como fallida. El árbol de dependencias se queda
   instalado, pero el servicio abortaba al ver el código de salida 1.
4. Adicionalmente, el parche anterior (`NpmBinShebangPatcher`) estaba escrito
   pero **nunca se invocaba** — era código muerto, y además ejecutar un
   `.bin` por shebang también necesita `execve` sobre un archivo de datos.

## Solución aplicada (v2.1.0 · versionCode 10)

En `ProjectRuntimeService.installDependencies()` para Node:

1. **Intento 1** — `npm install --no-audit --no-fund` con el entorno estándar
   más `ESBUILD_BINARY_PATH` apuntando a `node_modules/@esbuild/android-arm64/bin/esbuild`.
   Con esa variable, el `install.js` de esbuild aplica su propio mecanismo de
   sobreescritura (`applyManualBinaryPathOverride`) en lugar de buscar el
   binario por caminos que no existen en Android.
2. **Intento 2 (si el 1 falla)** — `npm install --no-audit --no-fund
   --ignore-scripts`. Los postinstall nativos (esbuild, rollup, node-gyp) no son
   fiables en Android; el árbol de dependencias se completa igual y npm sale
   con código 0.
3. **`postInstallRepair()`** tras toda instalación correcta:
   - `NpmBinShebangPatcher.patch()` — ahora sí se invoca; reescribe
     `#!/usr/bin/env node` de `node_modules/.bin` hacia el intérprete nativo
     (útil en dispositivos sin la restricción W^X, como Android 8/9).
   - `EsbuildAndroidRepair.repair()`:
     - garantiza `@esbuild/android-arm64` (binario compilado para bionic);
       si falta lo instala con `npm install --no-save --force --ignore-scripts`;
     - marca el binario como ejecutable;
     - inyecta la constante `ESBUILD_BINARY_PATH` en cada copia de
       `esbuild/lib/main.js` (mismo mecanismo interno de esbuild, idempotente);
     - **sonda** el binario con `--version` y registra en la consola del
       proyecto si el dispositivo permite ejecutarlo o si aplica la política W^X.
4. **Scripts npm sin shell** — `NpmScriptResolver.resolve()` reemplaza
   `npm run <script>` por la invocación directa del intérprete cuando el script
   es sencillo:

   | script npm | comando directo |
   | --- | --- |
   | `"dev": "vite"` | `node node_modules/vite/bin/vite.js --port {port} --host 0.0.0.0` |
   | `"start": "node src/server.ts"` | `node --experimental-strip-types src/server.ts` |
   | `"dev": "next dev"` | `node node_modules/next/dist/bin/next dev -p {port} -H 0.0.0.0` |

   Los scripts con operadores de shell (`&&`, `|`, `$VARIABLE`, globs) siguen
   el camino clásico `npm-cli.js run`. Esto elimina tanto el problema del
   `/usr/bin/env` como el `execve` sobre archivos de datos.

   Para Vite y Next.js se inyectan el puerto y el host del proyecto, de modo
   que el QR y la vista previa apunten al servidor real.

5. **Entorno de ejecución** — `EmbeddedRuntime.processEnvironment()` exporta
   `ESBUILD_BINARY_PATH` cuando el binario nativo existe, para que la API JS de
   esbuild lo lance en runtime (la resolución estándar de esbuild no contempla
   `process.platform === "android"` en `lib/main.js`).

## Verificación

- Compilación: `assembleDebug` verde con Gradle 8.13 + AGP 8.13.2 + Kotlin 2.3.10
  (SDK 36, JDK 21).
- Flujo de instalación replicado: postinstall fallando (código 1) → reintento
  `--ignore-scripts` → árbol completo (`vite`, `esbuild`) y salida 0.
- `@esbuild/android-arm64` instalable vía `npm install --no-save --force
  --ignore-scripts @esbuild/android-arm64@<versión>` (el `--force` supera el
  chequeo `EBADPLATFORM` si hiciera falta).
- Vite 6 dev server servido con el comando exacto que produce el resolver
  (`node node_modules/vite/bin/vite.js --port 8080 --host 0.0.0.0`),
  pre-bundling con esbuild operativo vía `ESBUILD_BINARY_PATH` y HTTP 200.
- Proyecto TypeScript (`examples/typescript-mini-vps`) ejecutado con
  `node --experimental-strip-types src/server.ts`, `/api/health` en JSON OK.

## Limitación conocida

En dispositivos que aplican la política W^X sin excepciones, el binario nativo
de esbuild no puede lanzarse como proceso hijo. En ese caso:

- la instalación de dependencias **sí** funciona (reintento `--ignore-scripts`);
- los scripts npm del proyecto **sí** arrancan (resolución sin shell);
- el pre-bundling de Vite puede fallar con un error de `spawn EACCES`; la
  consola del proyecto lo explica y sugiere `esbuild-wasm` para esos proyectos.
