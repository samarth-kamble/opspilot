"use client";

import { useRef, useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { toast } from "sonner";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { PasswordInput } from "@/components/shared/password-input";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { toApiError } from "@/lib/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import { credentialSchema, type CredentialValues, type FormKind } from "../schemas/auth";
import { useLogin, useRegistration, useForgotPassword, usePasswordReset } from "../hooks/use-auth-mutations";
import { AuthLink, useAuthNavigate } from "./auth-navigation";
import { AuthMessage } from "./auth-message";

const actions: Record<FormKind, string> = { login: 'Log in', register: 'Create account', 'forgot-password': 'Send reset link', 'reset-password': 'Reset password' };
export function CredentialForm({ kind, resetToken, onComplete, onInvalidLink }: { kind: FormKind; resetToken?: string; onComplete?: () => void; onInvalidLink?: () => void }) {
  const router = useRouter();
  const navigate = useAuthNavigate();
  const locked = useRef(false);
  const [completed, setCompleted] = useState(false);
  const login = useLogin(), registration = useRegistration(), forgot = useForgotPassword(), reset = usePasswordReset();
  const status = useAuthStore((state) => state.status);
  const { register, handleSubmit, setError, clearErrors, reset: resetForm, formState: { errors, isSubmitting } } = useForm<CredentialValues>({
    resolver: zodResolver(credentialSchema(kind)), defaultValues: { name: '', email: '', password: '', newPassword: '' },
  });
  const newPassword = kind === 'register' || kind === 'reset-password';
  const passwordName = kind === 'reset-password' ? 'newPassword' : 'password';
  const passwordIssue = errors[passwordName];
  const busy = isSubmitting || status === 'checking';
  const error = errors.root?.message;

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (locked.current) return;
    locked.current = true;
    try { await handleSubmit(async (values) => {
    clearErrors('root');
    try {
      if (kind === 'login') {
        await login.mutateAsync({ email: values.email, password: values.password }); resetForm();
      } else if (kind === 'register') {
        await registration.mutateAsync({ name: values.name, email: values.email, password: values.password }); resetForm();
        if (navigate) navigate('/verify-email'); else router.push('/verify-email');
      } else if (kind === 'forgot-password') {
        await forgot.mutateAsync({ email: values.email }); resetForm(); setCompleted(true);
      } else {
        if (!resetToken) throw new Error('Missing reset link');
        await reset.mutateAsync({ token: resetToken, newPassword: values.newPassword });
        toast.success("Password updated.", { id: "password-updated" });
        resetForm();
        onComplete?.();
      }
    } catch (failure) {
      const problem = toApiError(failure);
      if (kind === 'reset-password' && problem.status === 400 && !Object.keys(problem.fields).length) { onInvalidLink?.(); return; }
      for (const [field, message] of Object.entries(problem.fields)) setError(field as keyof CredentialValues, { message });
      setError('root', { message: problem.message });
    }
    })(event); } finally { locked.current = false; }
  }

  if (completed) return <AuthMessage>If an account uses this email, you’ll receive a password reset link.</AuthMessage>;
  return (
    <form noValidate onSubmit={submit} className="space-y-4" aria-label={actions[kind]} aria-busy={busy}>
      {kind === 'register' && <div className="space-y-2">
        <Label htmlFor="auth-name" className="sr-only">Full name</Label>
        <Input id="auth-name" {...register('name')} autoComplete="name" maxLength={150} disabled={busy} required className="h-11" placeholder="Your full name" aria-invalid={!!errors.name} aria-describedby={errors.name ? 'name-error' : undefined} />
        {errors.name && <p role="alert" id="name-error" className="text-xs text-critical">{errors.name.message}</p>}
      </div>}
      {kind !== 'reset-password' && <div className="space-y-2">
        <Label htmlFor="auth-email" className={kind === 'forgot-password' ? undefined : 'sr-only'}>Email address</Label>
        <Input id="auth-email" {...register('email')} type="email" autoComplete="email" maxLength={255} disabled={busy} required className="h-11" placeholder="you@example.com" aria-invalid={!!errors.email} aria-describedby={errors.email ? 'email-error' : undefined} />
        {errors.email && <p role="alert" id="email-error" className="text-xs text-critical">{errors.email.message}</p>}
      </div>}
      {kind !== 'forgot-password' && <div className="space-y-2">
        <Label htmlFor="auth-password" className="sr-only">{kind === 'reset-password' ? 'New password' : 'Password'}</Label>
        <PasswordInput id="auth-password" {...register(passwordName)} autoComplete={newPassword ? 'new-password' : 'current-password'} disabled={busy} required className="h-11" placeholder={newPassword ? 'Create a strong password' : 'Enter your password'} aria-invalid={!!passwordIssue} aria-describedby={passwordIssue ? 'password-error' : newPassword ? 'password-help' : undefined} />
        {kind === 'login' && <div className="text-right"><AuthLink href="/forgot-password" className="text-xs text-muted-foreground underline-offset-4 hover:text-foreground hover:underline">Forgot password?</AuthLink></div>}
        {newPassword && <p id="password-help" className="text-xs leading-5 text-muted-foreground">Use at least 15 characters.</p>}
        {passwordIssue && <p role="alert" id="password-error" className="text-xs text-critical">{passwordIssue.message}</p>}
      </div>}
      {error && <AuthMessage error>{error}</AuthMessage>}
      <Button type="submit" disabled={busy || (kind === 'reset-password' && !resetToken)} className="h-11 w-full">{isSubmitting ? 'Please wait…' : status === 'checking' ? 'Checking your session…' : actions[kind]}</Button>
    </form>
  );
}
