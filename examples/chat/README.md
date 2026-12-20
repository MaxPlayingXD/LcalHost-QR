# LocalHost Chat

Chat de ejemplo para probar el servidor HTTP + WebSocket de LocalHost QR. No usa Supabase, Firebase ni servicios externos.

## Incluye

- Registro e inicio de sesión local (cuentas SQLite del proyecto).
- Sesiones de siete días.
- Historial de mensajes guardado en SQLite.
- Actualización en tiempo real mediante WebSocket.
- Fotos de perfil guardadas en el almacenamiento del proyecto.
- Adjuntar imágenes a mensajes.
- Diseño adaptable a móvil.

## Preparación (una sola vez)

1. En LocalHost QR crea/selecciona el proyecto donde alojarás el chat.
2. Abre **Administrador SQL** y ejecuta las cuatro sentencias de [schema.sql](./schema.sql) una por una (el editor actual ejecuta una sentencia por vez).
3. En la configuración del proyecto activa WebSocket y configura la ruta `/ws`.
4. Selecciona la carpeta `examples/chat` como carpeta web del proyecto.
5. Inicia el servidor HTTP y WebSocket.
6. Abre la URL local desde los teléfonos conectados a la misma red.

## Uso

Cada persona crea su cuenta con nombre y contraseña (mínimo 8 caracteres). Después puede iniciar sesión, enviar mensajes, cambiar su foto de perfil y adjuntar imágenes. Los archivos se guardan en el almacenamiento privado del proyecto. El historial se conserva en la base SQLite del teléfono anfitrión.

La primera versión utiliza las rutas de datos/almacenamiento de LocalHost QR autenticadas con la sesión del usuario. Los usuarios autenticados tienen permiso de lectura/escritura en las rutas normales de datos y almacenamiento del proyecto; el token de administrador SQL no se expone en el navegador.

## Límites actuales

- Mensajes de texto hasta 2.000 caracteres.
- Archivos de imagen de hasta 5 MB.
- El historial se consulta mediante la API de tabla, que devuelve hasta 100 registros.
- Sin chats privados, grupos, indicadores de escritura, reacciones ni cifrado de extremo a extremo.
- El WebSocket del servidor sigue siendo un canal de difusión de mensajes para pruebas locales. No lo expongas a redes públicas ni lo consideres un sistema de mensajería de producción.
- HTTP local no cifra credenciales ni archivos en tránsito. Úsalo únicamente en una red de confianza.

## Esquema

El archivo [schema.sql](./schema.sql) crea `chat_messages` y `chat_profiles`. No elimina cuentas ni datos existentes.
