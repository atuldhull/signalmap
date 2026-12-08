import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import { fileURLToPath } from 'node:url'

// Built into ../web/site so the laptop server serves it at /web/site/ (same origin as the API).
// In dev, API calls go to the server on :8000. web/terrain.js is shared with the old dashboard, not copied.
const here = p => fileURLToPath(new URL(p, import.meta.url))
const API = ['/walks', '/live', '/analysis', '/validation', '/compare', '/report', '/contracts', '/health', '/ingest', '/runs', '/sessions', '/web']
export default defineConfig({
  plugins: [react()],
  base: './',
  resolve: {
    // web/terrain.js lives outside this package: point its imports at this package's three.
    alias: [
      { find: './vendor/three/OrbitControls.js', replacement: here('node_modules/three/examples/jsm/controls/OrbitControls.js') },
      { find: /^three$/, replacement: here('node_modules/three/build/three.module.js') },
    ],
  },
  server: {
    port: 5173,
    fs: { allow: [fileURLToPath(new URL('..', import.meta.url))] },
    proxy: Object.fromEntries(API.map(p => [p, 'http://localhost:8000'])),
  },
  build: { outDir: '../web/site', emptyOutDir: true, chunkSizeWarningLimit: 900 },
})
