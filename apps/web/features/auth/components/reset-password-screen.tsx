"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { useLinkFragment } from "../hooks/use-link-fragment";
import { AuthLink } from "./auth-navigation";
import { AuthScreen } from "./auth-screen";
import { CredentialForm } from "./credential-form";

export function ResetPasswordScreen() {
  const { state: link, clear } = useLinkFragment('token');
  const [complete, setComplete] = useState(false);
  const ready = link.status === 'ready';
  return <AuthScreen title={complete ? 'Password updated' : ready || link.status === 'loading' ? 'Choose a new password' : 'This reset link cannot be used'}
    description={complete ? 'Log in with your new password.' : !ready && link.status !== 'loading' ? 'Request a new password reset link.' : undefined}
    icon={complete ? 'success' : ready || link.status === 'loading' ? 'lock' : 'error'} footer={<AuthLink href="/login" className="font-medium text-primary underline-offset-4 hover:underline">Back to log in</AuthLink>}>
    {link.status === 'loading' && <p role="status" className="text-center text-sm text-muted-foreground">Checking your link…</p>}
    {!complete && ready && <CredentialForm kind="reset-password" resetToken={link.value} onInvalidLink={clear} onComplete={() => { clear(); setComplete(true); }} />}
    {!complete && !ready && link.status !== 'loading' && <Button nativeButton={false} render={<AuthLink href="/forgot-password" />} className="h-11 w-full">Request a new reset link</Button>}
  </AuthScreen>;
}
