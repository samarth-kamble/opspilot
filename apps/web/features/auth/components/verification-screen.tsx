"use client";

import { ApiError } from "@/lib/api/errors";
import { getPendingInvitation, invitationPath } from "@/lib/auth/pending-invitation";
import { getSessionManager } from "@/lib/auth/session";
import { useAuthStore } from "@/stores/auth-store";
import { useEffect, useRef, type FormEvent } from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { useLinkFragment } from "../hooks/use-link-fragment";
import { useEmailVerification, useResendVerification } from "../hooks/use-auth-mutations";
import { emailRequestSchema, type EmailValues } from "../schemas/auth";
import { AuthLink } from "./auth-navigation";
import { AuthMessage } from "./auth-message";
import { AuthScreen } from "./auth-screen";

export function VerificationScreen() {
  const { state: link, clear } = useLinkFragment('token');
  const started = useRef(false), resending = useRef(false);
  const verification = useEmailVerification(), resend = useResendVerification();
  const verify = verification.mutate;
  const { register, handleSubmit, formState: { errors, isSubmitting } } = useForm<EmailValues>({ resolver: zodResolver(emailRequestSchema), defaultValues: { email: '' } });
  useEffect(() => {
    if (link.status === 'ready' && !started.current) {
      started.current = true;
      verify({ token: link.value }, {
        onSuccess: async () => {
          const manager = getSessionManager();
          try {
            await manager.restore();
            const state = useAuthStore.getState();
            if (state.status === "authenticated" && state.accessToken && !state.user?.emailVerified) {
              await manager.refresh(state.accessToken);
            }
          } catch { /* Verification succeeded. Sign-in can recover the session. */ }
        },
        onSettled: clear,
      });
    }
  }, [link, verify, clear]);
  const checking = link.status === 'loading' || verification.isPending;
  const invalid = link.status === 'invalid' || (verification.error instanceof ApiError && verification.error.status === 400);
  const unavailable = !!verification.error && !invalid;
  const verified = verification.isSuccess;
  const returnToInvitation = verified && !!getPendingInvitation();
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (resending.current) return;
    resending.current = true;
    try { await handleSubmit(async (values) => {
      try { await resend.mutateAsync({ ...values }); } catch { /* Render the sanitized mutation error below. */ }
    })(event); } finally { resending.current = false; }
  }
  return <AuthScreen title={verification.isPending ? 'Verifying your email' : verified ? 'Email verified' : invalid ? 'This link cannot be used' : unavailable ? 'Unable to verify your email' : 'Check your inbox'}
    description={verified ? undefined : invalid ? 'Request a new verification link below.' : checking ? undefined : 'Use the verification link in your email to confirm your address.'}
    icon={verified ? 'success' : invalid ? 'error' : 'mail'} footer={<AuthLink href={returnToInvitation ? invitationPath : "/login"} className="font-medium text-primary underline-offset-4 hover:underline">{returnToInvitation ? "Return to invitation" : "Back to log in"}</AuthLink>}>
    {checking && <p role="status" className="text-center text-sm text-muted-foreground">Please wait…</p>}
    {verification.error && <AuthMessage error>{verification.error.message}</AuthMessage>}
    {!verified && !checking && <form onSubmit={submit} noValidate className="space-y-4" aria-label="Resend verification link" aria-busy={isSubmitting}>
      <div className="space-y-2"><Label htmlFor="verification-email">Email address</Label>
        <Input id="verification-email" {...register('email')} type="email" autoComplete="email" required maxLength={255} disabled={isSubmitting} placeholder="you@example.com" className="h-11" aria-invalid={!!errors.email} aria-describedby={errors.email ? 'verification-email-error' : undefined} />
        {errors.email && <p role="alert" id="verification-email-error" className="text-xs text-critical">{errors.email.message}</p>}
      </div>
      <Button type="submit" variant="outline" disabled={isSubmitting} className="h-11 w-full">{isSubmitting ? 'Sending…' : 'Resend verification link'}</Button>
      {resend.error && <AuthMessage error>{resend.error.message}</AuthMessage>}
      {resend.isSuccess && <AuthMessage>If your address needs verification, you’ll receive a new link.</AuthMessage>}
    </form>}
  </AuthScreen>;
}
