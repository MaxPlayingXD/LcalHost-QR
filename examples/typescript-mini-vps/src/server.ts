/**
 * typescript-mini-vps · LocalHost QR 2.0
 * Servidor HTTP mínimo escrito en TypeScript puro, sin dependencias npm.
 *
 * Node.js 23.6+ (incluido el Node 26.13.0 ARM64 de LocalHost QR) elimina los
 * tipos en tiempo de carga, así que este archivo .ts se ejecuta directamente
 * con `node src/server.ts` sin compilación previa ni ts-node/tsx.
 *
 * El motor de la app inyecta las variables de entorno PORT y HOST;
 * este servidor las respeta para que la vista previa y el QR apunten al
 * puerto correcto.
 */
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { randomUUID } from "node:crypto";

interface HealthPayload {
  status: string;
  runtime: string;
  nodeVersion: string;
  port: number;
  pid: number;
  uptimeSeconds: number;
  requestCount: number;
  startedAt: string;
}

const PORT: number = Number.parseInt(process.env.PORT ?? "8080", 10) || 8080;
const HOST: string = process.env.HOST ?? "0.0.0.0";
const BOOT_TIME: number = Date.now();

let requestCount: number = 0;

function htmlPage(): string {
  return `<!doctype html>
<html lang="es">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Mini VPS TypeScript · LocalHost QR</title>
  <style>
    body { font-family: system-ui, sans-serif; background: #101418; color: #e8edf2; margin: 0; padding: 2rem; }
    main { max-width: 640px; margin: 0 auto; }
    h1 { color: #4fc3f7; font-size: 1.5rem; }
    code, pre { background: #1b222b; border-radius: 8px; padding: 2px 6px; }
    pre { padding: 1rem; overflow-x: auto; }
    .ok { color: #7bd88f; font-weight: 600; }
  </style>
</head>
<body>
  <main>
    <h1>Mini VPS TypeScript</h1>
    <p class="ok">El runtime Node.js de LocalHost QR esta ejecutando este archivo .ts sin compilarlo antes.</p>
    <ul>
      <li>Ruta del proceso: <code>npm run start</code> → <code>node src/server.ts</code></li>
      <li>Node: <code>${process.version}</code></li>
      <li>Puerto: <code>${PORT}</code></li>
    </ul>
    <p>Endpoints de prueba:</p>
    <pre>/            esta pagina (HTML)
/api/health  estado del servidor en JSON
/api/echo?q= devuelve lo que envies en la consulta</pre>
  </main>
</body>
</html>`;
}

function healthPayload(): HealthPayload {
  return {
    status: "ok",
    runtime: "LocalHost QR · Node.js ARM64 embebido",
    nodeVersion: process.version,
    port: PORT,
    pid: process.pid,
    uptimeSeconds: Math.round((Date.now() - BOOT_TIME) / 1000),
    requestCount,
    startedAt: new Date(BOOT_TIME).toISOString()
  };
}

function sendJson(response: ServerResponse, body: unknown, status: number = 200): void {
  const payload = JSON.stringify(body, null, 2);
  response.writeHead(status, { "Content-Type": "application/json; charset=utf-8" });
  response.end(payload + "\n");
}

const server = createServer((request: IncomingMessage, response: ServerResponse): void => {
  requestCount += 1;
  const url = new URL(request.url ?? "/", `http://${request.headers.host ?? "localhost"}`);

  if (url.pathname === "/" || url.pathname === "/index.html") {
    response.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
    response.end(htmlPage());
    return;
  }
  if (url.pathname === "/api/health") {
    sendJson(response, healthPayload());
    return;
  }
  if (url.pathname === "/api/echo") {
    sendJson(response, {
      echo: url.searchParams.get("q") ?? "",
      requestId: randomUUID(),
      receivedAt: new Date().toISOString()
    });
    return;
  }
  sendJson(response, { error: "Ruta no encontrada", path: url.pathname }, 404);
});

server.listen(PORT, HOST, () => {
  console.log(`[mini-vps] TypeScript listo en http://${HOST}:${PORT}/`);
  console.log(`[mini-vps] Node ${process.version} · pid ${process.pid} · types stripping nativo`);
});

for (const signal of ["SIGTERM", "SIGINT"] as const) {
  process.on(signal, () => {
    console.log(`[mini-vps] recibido ${signal}, cerrando...`);
    server.close(() => process.exit(0));
  });
}
