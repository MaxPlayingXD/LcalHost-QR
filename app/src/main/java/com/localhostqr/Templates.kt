package com.localhostqr

import java.io.File

/**
 * Plantillas de proyecto "Nuevo proyecto con un clic". Cada plantilla escribe
 * su árbol de archivos base en el workspace del proyecto, listo para
 * instalar dependencias y ejecutarse desde IMPORTAR · EJECUTAR · CONSOLA.
 */
object Templates {

    data class Template(val id: String, val nameKey: String, val subKey: String)

    val ALL = listOf(
        Template("express", "tpl.express", "tpl.express.sub"),
        Template("viteReact", "tpl.viteReact", "tpl.viteReact.sub"),
        Template("viteVue", "tpl.viteVue", "tpl.viteVue.sub"),
        Template("vanillaTs", "tpl.vanillaTs", "tpl.vanillaTs.sub"),
        Template("static", "tpl.static", "tpl.static.sub")
    )

    fun byId(id: String): Template? = ALL.firstOrNull { it.id == id }

    /** Escribe la plantilla en el workspace. Devuelve el número de archivos creados. */
    fun create(workspace: File, templateId: String): Int {
        val hadContent = workspace.listFiles()?.isNotEmpty() == true
        require(!hadContent) { "El workspace del proyecto ya tiene archivos; usa otra carpeta o elimínalos primero." }
        workspace.mkdirs()
        return when (templateId) {
            "express" -> writeExpress(workspace)
            "viteReact" -> writeViteReact(workspace)
            "viteVue" -> writeViteVue(workspace)
            "vanillaTs" -> writeVanillaTs(workspace)
            "static" -> writeStatic(workspace)
            else -> throw IllegalArgumentException("Plantilla desconocida: $templateId")
        }
    }

    private fun write(vararg files: Pair<String, String>): Int {
        var count = 0
        for ((path, content) in files) {
            val target = File(path)
            target.parentFile?.mkdirs()
            target.writeText(content.trimIndent() + "\n", Charsets.UTF_8)
            count++
        }
        return count
    }

    private fun writeExpress(workspace: File): Int = write(
        File(workspace, "package.json").path to """
        {
          "name": "express-api",
          "version": "1.0.0",
          "private": true,
          "type": "commonjs",
          "scripts": {
            "start": "node server.js",
            "dev": "node server.js"
          },
          "dependencies": {
            "express": "^4.19.2"
          }
        }
        """,
        File(workspace, "server.js").path to """
        const express = require('express');
        const app = express();
        const port = Number(process.env.PORT) || 8080;

        app.use(express.json());

        app.get('/', (req, res) => {
          res.type('html').send('<h1>API Express funcionando</h1><p>Prueba /api/saludo</p>');
        });

        app.get('/api/saludo', (req, res) => {
          res.json({ ok: true, mensaje: 'Hola desde Express en LocalHost QR', hora: new Date().toISOString() });
        });

        app.post('/api/eco', (req, res) => {
          res.json({ ok: true, recibido: req.body });
        });

        app.listen(port, '0.0.0.0', () => {
          console.log('API Express escuchando en http://0.0.0.0:' + port);
        });
        """,
        File(workspace, "README.md").path to """
        # Express API (plantilla LocalHost QR)

        - `npm run start` inicia el servidor en el puerto del proyecto.
        - Endpoints: `GET /`, `GET /api/saludo`, `POST /api/eco`.
        """
    )

    private fun writeViteReact(workspace: File): Int = write(
        File(workspace, "package.json").path to """
        {
          "name": "vite-react-app",
          "version": "1.0.0",
          "private": true,
          "type": "module",
          "scripts": {
            "dev": "vite",
            "build": "vite build",
            "preview": "vite preview"
          },
          "dependencies": {
            "react": "^18.3.1",
            "react-dom": "^18.3.1"
          },
          "devDependencies": {
            "@vitejs/plugin-react": "^4.3.4",
            "vite": "^5.4.11"
          }
        }
        """,
        File(workspace, "vite.config.js").path to """
        import { defineConfig } from 'vite';
        import react from '@vitejs/plugin-react';

        export default defineConfig({
          plugins: [react()],
          server: {
            host: '0.0.0.0',
            port: Number(process.env.PORT) || 8080,
            strictPort: false,
            hmr: { clientPort: Number(process.env.PORT) || 8080 }
          }
        });
        """,
        File(workspace, "index.html").path to """
        <!doctype html>
        <html lang="es">
          <head>
            <meta charset="UTF-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0" />
            <title>Vite + React</title>
          </head>
          <body>
            <div id="root"></div>
            <script type="module" src="/src/main.jsx"></script>
          </body>
        </html>
        """,
        File(workspace, "src/main.jsx").path to """
        import React from 'react';
        import { createRoot } from 'react-dom/client';
        import App from './App.jsx';

        createRoot(document.getElementById('root')).render(<App />);
        """,
        File(workspace, "src/App.jsx").path to """
        import React, { useState } from 'react';

        export default function App() {
          const [contador, setContador] = useState(0);
          return (
            <div style={{ fontFamily: 'system-ui', padding: 24 }}>
              <h1>Vite + React en tu teléfono</h1>
              <p>Edita src/App.jsx y verás los cambios al instante (HMR).</p>
              <button onClick={() => setContador(contador + 1)}>
                Pulsado {contador} veces
              </button>
            </div>
          );
        }
        """,
        File(workspace, "README.md").path to """
        # Vite + React (plantilla LocalHost QR)

        - `npm run dev` arranca Vite en el puerto del proyecto con HMR.
        """
    )

    private fun writeViteVue(workspace: File): Int = write(
        File(workspace, "package.json").path to """
        {
          "name": "vite-vue-app",
          "version": "1.0.0",
          "private": true,
          "type": "module",
          "scripts": {
            "dev": "vite",
            "build": "vite build",
            "preview": "vite preview"
          },
          "dependencies": {
            "vue": "^3.5.13"
          },
          "devDependencies": {
            "@vitejs/plugin-vue": "^5.2.1",
            "vite": "^5.4.11"
          }
        }
        """,
        File(workspace, "vite.config.js").path to """
        import { defineConfig } from 'vite';
        import vue from '@vitejs/plugin-vue';

        export default defineConfig({
          plugins: [vue()],
          server: {
            host: '0.0.0.0',
            port: Number(process.env.PORT) || 8080,
            strictPort: false,
            hmr: { clientPort: Number(process.env.PORT) || 8080 }
          }
        });
        """,
        File(workspace, "index.html").path to """
        <!doctype html>
        <html lang="es">
          <head>
            <meta charset="UTF-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0" />
            <title>Vite + Vue</title>
          </head>
          <body>
            <div id="app"></div>
            <script type="module" src="/src/main.js"></script>
          </body>
        </html>
        """,
        File(workspace, "src/main.js").path to """
        import { createApp } from 'vue';
        import App from './App.vue';

        createApp(App).mount('#app');
        """,
        File(workspace, "src/App.vue").path to """
        <script setup>
        import { ref } from 'vue';
        const contador = ref(0);
        </script>

        <template>
          <div style="font-family: system-ui; padding: 24px">
            <h1>Vite + Vue en tu teléfono</h1>
            <p>Edita src/App.vue y verás los cambios al instante (HMR).</p>
            <button @click="contador++">Pulsado {{ contador }} veces</button>
          </div>
        </template>
        """,
        File(workspace, "README.md").path to """
        # Vite + Vue (plantilla LocalHost QR)

        - `npm run dev` arranca Vite en el puerto del proyecto con HMR.
        """
    )

    private fun writeVanillaTs(workspace: File): Int = write(
        File(workspace, "package.json").path to """
        {
          "name": "vanilla-ts-app",
          "version": "1.0.0",
          "private": true,
          "type": "module",
          "scripts": {
            "dev": "vite",
            "build": "tsc && vite build",
            "preview": "vite preview"
          },
          "devDependencies": {
            "typescript": "^5.7.2",
            "vite": "^5.4.11"
          }
        }
        """,
        File(workspace, "tsconfig.json").path to """
        {
          "compilerOptions": {
            "target": "ES2022",
            "module": "ESNext",
            "moduleResolution": "bundler",
            "strict": true,
            "noEmit": true,
            "skipLibCheck": true
          },
          "include": ["src"]
        }
        """,
        File(workspace, "index.html").path to """
        <!doctype html>
        <html lang="es">
          <head>
            <meta charset="UTF-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0" />
            <title>Vanilla TypeScript</title>
          </head>
          <body>
            <div id="app"></div>
            <script type="module" src="/src/main.ts"></script>
          </body>
        </html>
        """,
        File(workspace, "src/main.ts").path to """
        interface Contador {
          valor: number;
          incrementar(): number;
        }

        const contador: Contador = {
          valor: 0,
          incrementar() {
            this.valor += 1;
            return this.valor;
          }
        };

        const app = document.querySelector<HTMLDivElement>('#app');
        if (app) {
          app.innerHTML = `
            <div style="font-family: system-ui; padding: 24px">
              <h1>TypeScript + Vite en tu teléfono</h1>
              <p>Edita src/main.ts y recarga.</p>
              <button id="btn">Pulsar</button>
              <span id="out"></span>
            </div>
          `;
          const salida = app.querySelector<HTMLSpanElement>('#out');
          app.querySelector<HTMLButtonElement>('#btn')?.addEventListener('click', () => {
            if (salida) salida.textContent = String(contador.incrementar());
          });
        }
        """,
        File(workspace, "README.md").path to """
        # Vanilla TypeScript (plantilla LocalHost QR)

        - `npm run dev` sirve el proyecto; Vite compila TypeScript al vuelo.
        """
    )

    private fun writeStatic(workspace: File): Int = write(
        File(workspace, "index.html").path to """
        <!doctype html>
        <html lang="es">
          <head>
            <meta charset="UTF-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0" />
            <link rel="stylesheet" href="styles.css" />
            <title>Mi web estática</title>
          </head>
          <body>
            <main>
              <h1>Funciona desde tu teléfono</h1>
              <p>Edita index.html, styles.css o app.js y comparte el QR.</p>
              <button id="btn">Saludar</button>
            </main>
            <script src="app.js"></script>
          </body>
        </html>
        """,
        File(workspace, "styles.css").path to """
        body {
          margin: 0;
          font-family: system-ui, sans-serif;
          background: #101412;
          color: #f3f6f4;
          display: grid;
          place-items: center;
          min-height: 100vh;
        }
        main { max-width: 30rem; padding: 2rem; text-align: center; }
        button {
          padding: 0.6rem 1.2rem;
          border-radius: 12px;
          border: 1px solid #343f39;
          background: #ebeeed;
          color: #0c1611;
          font-size: 1rem;
        }
        """,
        File(workspace, "app.js").path to """
        document.querySelector('#btn')?.addEventListener('click', () => {
          alert('Hola desde tu servidor local');
        });
        """,
        File(workspace, "README.md").path to """
        # Web estática (plantilla LocalHost QR)

        - Sin dependencias: pulsa INICIAR y comparte el QR.
        """
    )
}
