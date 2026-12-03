import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    proxy: {
      '/gdrive-proxy': {
        target: 'https://www.googleapis.com/drive/v3',
        changeOrigin: true,
        followRedirects: true,
        rewrite: (path) => path.replace(/^\/gdrive-proxy/, ''),
      },
    },
  },
  optimizeDeps: {
    exclude: ['pdfjs-dist'],
  },
  build: {
    target: 'es2022',
    outDir: 'dist',
  },
});
