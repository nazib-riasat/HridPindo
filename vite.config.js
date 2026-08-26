import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import { VitePWA } from 'vite-plugin-pwa';

export default defineConfig({
  plugins: [
    react(),
    VitePWA({
      registerType: 'autoUpdate',
      devOptions: { enabled: true, type: 'module' },
      includeAssets: ['favicon.svg', 'apple-touch-icon.png', 'icon-192.png', 'icon-512.png', 'icon-512-maskable.png'],
      manifest: {
        name: 'HridPindo — Remote Cardiac Rehabilitation',
        short_name: 'HridPindo',
        description: 'Guideline-based remote cardiac rehabilitation for Bangladesh — vitals tracking, doctor-prescribed rehab plans, and telemedicine.',
        theme_color: '#0D7C7C',
        background_color: '#F5F6FA',
        display: 'standalone',
        orientation: 'portrait-primary',
        start_url: '/',
        scope: '/',
        icons: [
          { src: '/icon-192.png', sizes: '192x192', type: 'image/png', purpose: 'any' },
          { src: '/icon-512.png', sizes: '512x512', type: 'image/png', purpose: 'any' },
          { src: '/icon-512-maskable.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' },
        ],
      },
      workbox: {
        globPatterns: ['**/*.{js,css,html,ico,png,svg,woff2}'],
        // Tesseract pulls in a sizeable wasm/JS bundle; lift the cap so the
        // main chunk still gets precached.
        maximumFileSizeToCacheInBytes: 6 * 1024 * 1024,
        runtimeCaching: [
          {
            urlPattern: /^https:\/\/fonts\.(googleapis|gstatic)\.com/,
            handler: 'CacheFirst',
            options: { cacheName: 'google-fonts', expiration: { maxEntries: 20, maxAgeSeconds: 365 * 24 * 60 * 60 } },
          },
        ],
      },
    }),
  ],
  server: {
    port: 5173,
    host: true,
    allowedHosts: ['.trycloudflare.com', '.ngrok-free.app', '.ngrok.app'],
  },
  test: {
    // Scope discovery to src/. Left to its default, a bare `npx vitest run` at
    // the repo root walked android/, ios/, dist/ and a 1.4 MB stray HTML file,
    // found NOTHING, and exited — so the documented verify command reported a
    // green run of ZERO tests. Explicit include = the command means what it says.
    include: ['src/**/*.{test,spec}.{js,jsx,ts,tsx}'],
  },
});
