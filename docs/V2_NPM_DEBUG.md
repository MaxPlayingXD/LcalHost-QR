# LocalHost QR 2.0 · Diagnóstico y solución del fallo de `npm start` en Android

Este documento registra por qué los proyectos Node.js fallaban al ejecutar
`npm start` / `npm run <script>` dentro de LocalHost QR 2.0 y cómo se resolvió.

## Síntoma

Al importar un proyecto Node.js (por ejemplo, uno TypeScript con
`"start": "node src/server.ts"` o cualquier script que invoque un bin de
npm como `cowsay`, `tsx`, `nodemon`, `vite`), el servicio arrancaba,
`npm install` podía completarse, pero al ejecutar el script el proceso
terminaba con un código distinto de cero y el panel marcaba el proyecto
como `FAILED`.

## Causa raíz: Android no tiene `/usr/bin/env`

La cadena de ejecución cuando se pulsa **INICIAR PROYECTO** en un proyecto
con script npm es:

```
ProjectRuntimeService.buildStartCommand()
  → node <filesDir>/embedded/node/npm/bin/npm-cli.js run <script>
    → npm lanza /system/bin/sh -c "<script>"
      → sh resuelve el comando en node_modules/.bin/<bin> (npm lo añade al PATH)
        → execve del archivo .bin
```

Los archivos a los que npm enlaza en `node_modules/.bin` son scripts de
JavaScript cuya primera línea es casi siempre:

```
#!/usr/bin/env node
```

El kernel de Linux interpreta esa línea y lanza el intérprete declarado.
En una distribución Linux normal, `/usr/bin/env` existe y busca `node` en
el `PATH`. **Android no es un Linux rootfs estándar: no existe
`/usr/bin/env`** (tampoco `/bin/bash`). El resultado es que `execve`
devuelve `ENOENT` y el shell informa `not found` o `No such file or
directory`, aunque el binario exista y `node` esté en el `PATH`.

No es un problema del runtime Node de la APK (ese se invoca directamente
como `node <archivo>` y por eso funciona) ni de npm: es el mismo problema
que hace que Termux necesite `termux-exec` para ejecutar bins de npm.

## Solución aplicada

Nuevo componente `NpmBinShebangPatcher.kt`, invocado por
`ProjectRuntimeService` tras cada instalación de dependencias y antes de
arrancar el proyecto:

1. Recorre los directorios `node_modules/.bin` (incluidos los anidados de
   paquetes con scope, hasta profundidad 6).
2. Resuelve cada entrada (npm crea enlaces simbólicos) y comprueba que el
   archivo apuntado esté dentro de `node_modules`.
3. Si la primera línea es incompatible la reescribe:

   | Shebang original | Shebang resultante |
   | --- | --- |
   | `#!/usr/bin/env node` | `#!/<nativeLibraryDir>/libnode_cli.so` |
   | `#!/usr/bin/env nodejs` | `#!/<nativeLibraryDir>/libnode_cli.so` |
   | `#!/usr/bin/env python3` | `#!/<nativeLibraryDir>/libpython_cli.so` |
   | `#!/usr/bin/env node --flag` | `#!/<...>/libnode_cli.so --flag` |
   | `#!/usr/bin/env sh/bash/ash/dash` | `#!/system/bin/sh` |
   | `#!/bin/bash`, `#!/usr/bin/bash` | `#!/system/bin/sh` |

   El shebang se escribe apuntando al intérprete nativo incluido en la APK
   (`nativeLibraryDir`), que es la única ubicación ejecutable permitida en
   Android moderno. Se respeta el límite del kernel de 256 bytes por
   shebang; los casos no contemplados (intérpretes desconocidos) se
   dejan intactos.
4. La reescritura es atómica y conserva los permisos de ejecución; es
   idempotente: una segunda pasada no modifica nada.

## Verificación realizada

Con el mismo npm incluido en la APK (npm 11.20.0 del runtime
`fellow99/aosp-node-cli` v26.13.0, SHA-256 verificado) se replicó el
pipeline exacto de la app (`node npm-cli.js install --no-audit --no-fund`
y después `node npm-cli.js run start`):

- Proyecto de ejemplo `examples/typescript-mini-vps` (TypeScript puro, sin
  dependencias): `npm install` OK, `npm run start` OK, servidor HTTP
  respondiendo 200 en `/` y `/api/health`.
- Paquete real `cowsay@1.6.0` (su bin declara `#!/usr/bin/env node`):
  después del parche, `npm run start` ejecuta el bin correctamente y la
  segunda pasada del parcheador no cambia nada.
- Casos límite probados en el parcheador: shebangs con CRLF, con un flag
  (`node --max-old-space-size=512`), `#!/bin/bash`, `#!/usr/bin/env sh`,
  `#!/usr/bin/env python3`, bins anidados en `@scope/.../node_modules/.bin`
  y archivos sin shebang (se dejan intactos).
- La clase Kotlin se compiló y ejecutó en JVM para validar la lógica; el
  build de Gradle de CI valida la compilación completa de la app.

## Qué esperar ahora

- Un proyecto TypeScript sin dependencias (como el ejemplo) arranca
  directamente: Node 26 elimina los tipos en tiempo de carga (type
  stripping nativo), sin `tsc`, `ts-node` ni `tsx`.
- Los scripts npm que invoquen bins de paquetes instalados funcionan tras
  el parche automático.
- Sigue sin soportarse: paquetes que compilan extensiones nativas con
  `node-gyp` (no hay toolchain C en el dispositivo) y bins que apunten a
  binarios glibc de Linux precompilados.

## Cómo repetir la prueba en la app

1. Copia `examples/typescript-mini-vps` al teléfono.
2. **Administrador de proyectos** → selecciona la carpeta → **INICIAR PROYECTO**.
3. La consola debe mostrar `npm install`, `npm run start` y el log del
   servidor; la vista previa en `http://127.0.0.1:<puerto>/` renderiza la
   página y `/api/health` devuelve el estado del runtime.
