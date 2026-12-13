import type { ReactNode } from "react";
import { AccountSettingsLayout } from "@/features/account/components/account-settings-layout";

export default function Layout({ children }: { children: ReactNode }) {
  return <AccountSettingsLayout>{children}</AccountSettingsLayout>;
}
