import type { ReactNode } from "react";
import { AuthLayout } from "@/components/layouts/auth-layout";
import { AuthHeaderAction, AuthNavigationProvider } from "@/features/auth/components/auth-navigation";
import "./auth.css";

export default function AuthenticationLayout({ children }: { children: ReactNode }) {
  return (
    <AuthNavigationProvider>
      <AuthLayout headerAction={<AuthHeaderAction />}>{children}</AuthLayout>
    </AuthNavigationProvider>
  );
}
