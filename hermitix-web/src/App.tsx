/**
 * App.tsx —— 应用壳：会话 Provider ＋ 路由。
 *
 * AUTH-01 切片后不再直接渲染业务页：受保护入口由 routes.tsx 按会话 fail-closed 兜底，
 * 无有效会话一律落登录页（禁未登录即渲染工作台内容）。
 */

import { BrowserRouter } from 'react-router-dom';
import AppRoutes from './app/routes';
import { AuthProvider } from './auth/AuthProvider';

export default function App(): React.JSX.Element {
  return (
    <BrowserRouter>
      <AuthProvider>
        <AppRoutes />
      </AuthProvider>
    </BrowserRouter>
  );
}
