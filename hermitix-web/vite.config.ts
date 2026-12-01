import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

const workspaceTemp = process.env.HERMITIX_TMP_DIR;
if (!workspaceTemp) {
  throw new Error('HERMITIX_TMP_DIR must point to the repository .tmp directory');
}

export default defineConfig({
  plugins: [react()],
  cacheDir: `${workspaceTemp}/vite`,
  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
    proxy: {
      '/actuator': 'http://127.0.0.1:8080',
    },
  },
  preview: {
    host: '127.0.0.1',
    port: 4173,
    strictPort: true,
  },
  test: {
    environment: 'jsdom',
    setupFiles: './src/test-setup.ts',
    restoreMocks: true,
  },
});
