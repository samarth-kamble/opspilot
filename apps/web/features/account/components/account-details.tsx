"use client";

import Link from "next/link";
import { SettingsSection } from "@/components/layouts/settings/settings-section";
import { ColorThemeSwitch } from "@/components/shared/color-theme-switch";
import { Button } from "@/components/ui/button";
import { useAuthStore } from "@/stores/auth-store";

export function AccountProfile() {
  const user = useAuthStore((state) => state.user);
  if (!user) return null;
  return (
    <SettingsSection id="account-profile-heading" title="Profile">
      <dl className="grid gap-4 text-sm sm:grid-cols-2">
        <div className="min-w-0 space-y-2">
          <dt className="font-medium">Name</dt>
          <dd className="rounded-md border border-border bg-muted/30 px-3 py-3 wrap-anywhere">{user.name}</dd>
        </div>
        <div className="min-w-0 space-y-2">
          <dt className="font-medium">Email address</dt>
          <dd className="rounded-md border border-border bg-muted/30 px-3 py-3 wrap-anywhere">{user.email}</dd>
        </div>
        <div className="space-y-1">
          <dt className="font-medium">Email verification</dt>
          <dd className="text-muted-foreground">{user.emailVerified ? "Verified" : "Not verified"}</dd>
        </div>
      </dl>
    </SettingsSection>
  );
}

export function AccountSecurity() {
  const verified = useAuthStore((state) => state.user?.emailVerified);
  return (
    <div className="divide-y divide-border">
      <SettingsSection id="account-verification-heading" title="Email verification">
        {verified ? <p className="text-sm text-muted-foreground">Your email is verified.</p> : (
          <Button className="h-10 px-4" nativeButton={false} variant="outline" render={<Link href="/verify-email" />}>Verify email</Button>
        )}
      </SettingsSection>
      <SettingsSection id="account-recovery-heading" title="Password recovery">
        <Button className="h-10 px-4" nativeButton={false} variant="outline" render={<Link href="/forgot-password" />}>Reset password</Button>
      </SettingsSection>
    </div>
  );
}

export function AccountAppearance() {
  return (
    <SettingsSection id="account-theme-heading" title="Color theme">
      <ColorThemeSwitch showLabels />
    </SettingsSection>
  );
}
