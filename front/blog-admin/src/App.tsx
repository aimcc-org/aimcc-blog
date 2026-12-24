import { Alert, Spin } from "antd";
import { useSession } from "./hooks/useSession";
import AdminLayout from "./layout/AdminLayout";
import type { AdminMenuKey } from "./layout/AdminLayout/types";
import LoginPage from "./pages/LoginPage";
import PublishPage from "./pages/PublishPage";
import DraftsPage from "./pages/DraftsPage";
import PushPage from "./pages/PushPage";

/**
 * 生产环境页面挂在 /admin/ 下，浏览器 pathname 带 /admin 前缀；
 * 路由判断前先把 base 前缀剥掉，本地 dev（base 为 /）则原样使用。
 */
function resolveActiveKey(): AdminMenuKey {
  const prefix = import.meta.env.BASE_URL.replace(/\/$/, "");
  const path = window.location.pathname;
  const route =
    prefix && path.startsWith(prefix) ? path.slice(prefix.length) || "/" : path;
  if (route.startsWith("/push")) return "push";
  if (route.startsWith("/publish")) return "publish";
  return "home";
}

export default function App() {
  const session = useSession();
  const activeKey = resolveActiveKey();

  if (session.status === "loading")
    return (
      <div className="login-page">
        <div className="login-loading">
          <Spin size="large" />
          <span>正在验证登录状态…</span>
        </div>
      </div>
    );
  if (session.status === "login") return <LoginPage session={session} />;

  return (
    <AdminLayout
      activeKey={activeKey}
      busy={session.busy}
      logout={session.logout}
    >
      {session.error && <Alert type="error" message={session.error} />}
      {activeKey === "push" ? (
        <PushPage />
      ) : activeKey === "publish" ? (
        <PublishPage key={session.accountId} accountId={session.accountId} />
      ) : (
        <DraftsPage key={session.accountId} accountId={session.accountId} />
      )}
    </AdminLayout>
  );
}
