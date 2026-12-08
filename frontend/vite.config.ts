import vue from '@vitejs/plugin-vue';
import { defineConfig } from 'vite';

// `npm run dev`   serves the app with hot reload; run the Java side with `mvn compile exec:exec "-Dstudio.dev=true"`.
// `npm run build` writes the app as separate files into src/main/resources/ui, which Java serves with loadResources.
// Port 5174 so it can run next to Parsel's dev server (5173).
export default defineConfig({
  plugins: [vue()],
  base: './',
  server: { host: '127.0.0.1', port: 5174, strictPort: true },
  build: { outDir: '../src/main/resources/ui', emptyOutDir: true, target: 'es2022', chunkSizeWarningLimit: 1500 },
});
