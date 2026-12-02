import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

const workspaceTemp = process.env.HERMITIX_TMP_DIR;
if (!workspaceTemp) {
  throw new Error('HERMITIX_TMP_DIR must point to the repository .tmp directory');
}

export default defineConfig(({ command }) => {
  // 后端接口地址属反硬编码禁止项：dev/preview 的代理目标必须由环境变量注入，
  // 缺失即显式失败（与 HERMITIX_TMP_DIR 同一 fail-fast 先例）；vitest 不经代理不要求。
  const backendOrigin = process.env.HERMITIX_BACKEND_ORIGIN;
  const servesProxy = command === 'serve' && !process.env.VITEST;
  if (servesProxy && !backendOrigin) {
    throw new Error(
      'HERMITIX_BACKEND_ORIGIN must point to the backend origin, e.g. http://127.0.0.1:8080'
    );
  }
  return {
    plugins: [react()],
    cacheDir: `${workspaceTemp}/vite`,
    server: {
      // dev/preview 自有 socket（工具参数，非业务接口）：可覆盖，默认仅绑 localhost 不对外暴露
      host: process.env.HERMITIX_DEV_HOST || '127.0.0.1',
      port: Number(process.env.HERMITIX_DEV_PORT || 5173),
      strictPort: true,
      proxy: backendOrigin ? { '/actuator': backendOrigin } : undefined,
    },
    preview: {
      host: process.env.HERMITIX_DEV_HOST || '127.0.0.1',
      port: Number(process.env.HERMITIX_DEV_PORT || 4173),
      strictPort: true,
    },
    test: {
      environment: 'jsdom',
      setupFiles: './src/test-setup.ts',
      restoreMocks: true,
    },
  };
});