# typescript-mini-vps · proyecto de prueba para LocalHost QR 2.0

Servidor HTTP mínimo en **TypeScript puro, sin dependencias npm**, pensado para
verificar que el runtime Node.js embebido de LocalHost QR 2.0 puede montar y
servir un proyecto TypeScript real desde la app.

## Qué prueba este proyecto

1. **Importación**: la app detecta `package.json` y el script `start`.
2. **Instalación**: `npm install --no-audit --no-fund` corre dentro del proyecto (no hay dependencias, así que termina rápido incluso sin red).
3. **Arranque**: `npm run start` → `node src/server.ts`. Node 26 elimina los tipos de TypeScript en tiempo de carga (type stripping nativo), por lo que no hace falta compilar, ni `ts-node`, ni `tsx`.
4. **Vista previa**: abre `http://127.0.0.1:<puerto>/` en la vista previa de la app o escanea el QR desde otro dispositivo de la misma red.

## Cómo usarlo en la app

1. Copia esta carpeta (`examples/typescript-mini-vps`) al almacenamiento del teléfono.
2. En **Administrador de proyectos**, selecciona la carpeta con el selector de carpetas de Android.
3. Pulsa **INICIAR PROYECTO** (o primero **Instalar dependencias** y luego iniciar).
4. En la consola deberías ver:

```
$ npm install
...
$ npm run start
> typescript-mini-vps@1.0.0 start
> node src/server.ts
[mini-vps] TypeScript listo en http://0.0.0.0:8080/
```

5. Pulsa **Abrir proyecto en vista previa**: la página "Mini VPS TypeScript" debe renderizarse.

## Endpoints

| Ruta | Respuesta |
| --- | --- |
| `/` | Página HTML de estado |
| `/api/health` | JSON con versión de Node, puerto, uptime y contador de peticiones |
| `/api/echo?q=texto` | Devuelve el texto enviado, con un id de petición |
| cualquier otra | JSON 404 |

## Notas técnicas

- El servidor enlaza a `0.0.0.0` y respeta las variables de entorno `PORT` y `HOST` que la app inyecta al proceso.
- Usa sintaxis TypeScript **borrable** (tipos y anotaciones), compatible con el type stripping de Node; no usa enums, namespaces ni decoradores.
- `tsconfig.json` solo sirve para el editor; no se compila nada antes de ejecutar.
