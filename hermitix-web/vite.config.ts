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
      // hardcode-exempt: 错误信息中的示例地址仅作文案，真实目标由 HERMITIX_BACKEND_ORIGIN 注入
      'HERMITIX_BACKEND_ORIGIN must point to the backend origin, e.g. http://127.0.0.1:8080'
    );
  }
  return {
    plugins: [react()],
    cacheDir: `${workspaceTemp}/vite`,
    server: {
      // dev/preview 自有 socket（工具参数，非业务接口）：可覆盖，默认仅绑 localhost 不对外暴露；hardcode-exempt: 注释文案中的主机名，非配置值
      host: process.env.HERMITIX_DEV_HOST || '127.0.0.1', // hardcode-exempt: dev 自有 socket 默认仅绑 localhost，可被 HERMITIX_DEV_HOST 覆盖（工具参数非业务接口）
      port: Number(process.env.HERMITIX_DEV_PORT || 5173), // hardcode-exempt: dev 自有 socket 默认端口，可被 HERMITIX_DEV_PORT 覆盖（工具参数非业务接口）
      strictPort: true,
      // /api 代理：认证与业务接口（相对路径走代理，真实目标由 HERMITIX_BACKEND_ORIGIN 注入）
      proxy: backendOrigin ? { '/actuator': backendOrigin, '/api': backendOrigin } : undefined,
    },
    preview: {
      host: process.env.HERMITIX_DEV_HOST || '127.0.0.1', // hardcode-exempt: preview 自有 socket 默认仅绑 localhost，可被 HERMITIX_DEV_HOST 覆盖（工具参数非业务接口）
      port: Number(process.env.HERMITIX_DEV_PORT || 4173), // hardcode-exempt: preview 自有 socket 默认端口，可被 HERMITIX_DEV_PORT 覆盖（工具参数非业务接口）
      strictPort: true,
      // 与 server 同口径：preview（生产构建本地验证）同样只走代理，禁直连绝对地址
      // /api 代理：认证与业务接口（相对路径走代理，真实目标由 HERMITIX_BACKEND_ORIGIN 注入）
      proxy: backendOrigin ? { '/actuator': backendOrigin, '/api': backendOrigin } : undefined,
    },
    test: {
      environment: 'jsdom',
      setupFiles: './src/test-setup.ts',
      restoreMocks: true,
    },
  };
});