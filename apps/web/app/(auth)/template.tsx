import type { ReactNode } from "react";

export default function AuthenticationTemplate({ children }: { children: ReactNode }) {
  return <div className="auth-screen">{children}</div>;
}
