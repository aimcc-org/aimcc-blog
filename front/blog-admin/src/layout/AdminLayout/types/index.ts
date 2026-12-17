import type { ReactNode } from "react";

export type AdminMenuKey = "home" | "publish" | "push";

export interface AdminLayoutProps {
  activeKey: AdminMenuKey;
  busy: boolean;
  logout: () => Promise<void>;
  children: ReactNode;
}
