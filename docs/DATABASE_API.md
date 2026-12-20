# LocalHost QR — SQLite y API HTTP

## Cómo abrir el administrador
1. Selecciona un proyecto en LocalHost QR.
2. Pulsa **ABRIR ADMINISTRADOR SQL Y API**.
3. La primera apertura crea la base de datos privada de ese proyecto.
4. Para que otros dispositivos consuman la API, inicia el servidor HTTP del proyecto.

Cada proyecto tiene su propio archivo SQLite. Crear otro proyecto crea otro espacio de datos. No se comparte ninguna tabla ni token entre proyectos.

## Editor SQL
El editor ejecuta sentencias SQLite reales. Ejemplo:

```sql
CREATE TABLE IF NOT EXISTS clientes (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  nombre TEXT NOT NULL,
  correo TEXT UNIQUE,
  creado_en TEXT DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO clientes (nombre, correo)
VALUES ('Ariel', 'ariel@example.test');

SELECT * FROM clientes ORDER BY id DESC;
```

Las consultas de lectura muestran un máximo de 1 000 filas. Las tablas internas que empiezan por `_lh_` están reservadas para usuarios, sesiones, tokens, almacenamiento y estadísticas.

## Dirección base
Con el servidor activo, la API está disponible en:

```text
http://IP_DEL_TELEFONO:PUERTO/__api/v1
```

El panel muestra la dirección que detecta el teléfono. Todos los clientes deben poder alcanzar el teléfono anfitrión por la misma red.

## Autenticación y permisos
En el panel puedes crear tokens de:
- **Solo lectura:** consultar tablas, estadísticas y listar/descargar archivos.
- **Lectura y escritura:** además puede insertar registros y subir/eliminar archivos.

El token administrador permite ejecutar SQL remoto en `POST /query`. No lo incluyas en el JavaScript de una web pública; úsalo solo en herramientas de administración que controles. Los tokens pertenecen a un solo proyecto.

Las rutas de registro e inicio de sesión se pueden llamar sin token API. Las contraseñas se derivan con PBKDF2-HMAC-SHA256 y las sesiones duran siete días. Envía la sesión como `Authorization: Bearer SESSION_TOKEN` a `GET /auth/me`.

## Endpoints

| Método | Ruta | Permiso | Uso |
|---|---|---|---|
| GET | `/health` | Público | Estado de la API |
| POST | `/auth/register` | Público | Registrar usuario |
| POST | `/auth/login` | Público | Iniciar sesión |
| GET | `/auth/me` | Sesión | Consultar sesión actual |
| GET | `/tables` | Lectura | Listar tablas de usuario |
| GET | `/data/{tabla}` | Lectura | Leer hasta 100 registros |
| POST | `/data/{tabla}` | Escritura | Insertar un registro JSON |
| PATCH | `/data/{tabla}/{id}` | Escritura | Actualizar campos de un registro |
| DELETE | `/data/{tabla}/{id}` | Escritura | Eliminar un registro por su ID |
| GET | `/stats` | Lectura | Estadísticas de la base |
| GET | `/storage` | Lectura | Listar archivos |
| POST | `/storage` | Escritura | Subir archivo en base64 |
| GET | `/storage/{nombre}` | Lectura | Descargar archivo |
| DELETE | `/storage/{nombre}` | Escritura | Eliminar archivo |
| POST | `/query` | Administrador | Ejecutar SQL |

Todas las rutas de la tabla se añaden a `/__api/v1`. Las operaciones JSON usan `Content-Type: application/json`. Para rutas protegidas, envía el token en `Authorization: Bearer TU_TOKEN`.

### Registrar e iniciar sesión

```js
const response = await fetch(API + "/auth/register", {
  method: "POST",
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify({ username: "usuario1", password: "una-clave-segura" })
});
const session = await response.json();
```

### Leer e insertar registros

```js
const headers = {
  "Authorization": "Bearer TOKEN_DE_LECTURA_O_ESCRITURA",
  "Content-Type": "application/json"
};

const rows = await fetch(API + "/data/clientes", { headers }).then(r => r.json());

const inserted = await fetch(API + "/data/clientes", {
  method: "POST",
  headers,
  body: JSON.stringify({ nombre: "Cliente nuevo", correo: "cliente@example.test" })
}).then(r => r.json());
```

### Subir un archivo

Envía `{ name, mimeType, base64 }` a `POST /storage` con un token de escritura. El límite por archivo es 5 MB.

### Actualizar y eliminar registros

```js
await fetch(API + "/data/clientes/12", {
  method: "PATCH",
  headers,
  body: JSON.stringify({ nombre: "Nombre actualizado" })
});

await fetch(API + "/data/clientes/12", {
  method: "DELETE",
  headers
});
```

El endpoint PATCH/DELETE presupone una columna primaria llamada `id`.

## WebSocket autenticado

El endpoint WebSocket configurado en el proyecto requiere una sesión válida de ese mismo proyecto. Primero inicia sesión con `POST /auth/login` y usa el `sessionToken` recibido en la URL de conexión:

```js
const ws = new WebSocket(
  `ws://IP_DEL_TELEFONO:PUERTO/ws?token=${encodeURIComponent(sessionToken)}`
);
```

Cambia `/ws` por la ruta configurada en la app. Los mensajes de texto se retransmiten a los clientes conectados; el servidor limita cada mensaje a 64 KiB. El canal no cifra el tráfico.

## Límites y seguridad actuales
- El panel muestra las conexiones WebSocket activas, las consultas, las peticiones API, los usuarios y el almacenamiento.
- El servidor es local y debe permanecer activo para que otros dispositivos accedan a los datos.
- El transporte HTTP actual no usa TLS. No uses estas credenciales en redes Wi-Fi públicas o no confiables.
- El cuerpo máximo de una petición API es 8 MB; cada archivo almacenado admite hasta 5 MB.
- El token administrador concede control completo de SQL. No se debe exponer a clientes no confiables.
- La API se ejecuta en el teléfono anfitrión; no sincroniza automáticamente con Internet ni con otros teléfonos.
- Las tablas de usuario se consultan mediante endpoints con identificadores de tabla validados. La API no acepta SQL arbitrario con tokens normales.

## Evolución futura
SQLite es la elección inicial porque está integrado en Android, no necesita un proceso externo y permite operar sin conexión. La API mantiene una frontera clara entre las webs y la persistencia. Una versión futura podrá añadir PostgreSQL como motor remoto para sincronización multi-dispositivo, sin convertir esta primera versión en dependiente de un servidor externo.
