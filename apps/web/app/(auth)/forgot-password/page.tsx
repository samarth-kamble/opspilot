import type { Metadata } from "next";
import { AuthScreen } from "@/features/auth/components/auth-screen";
import { AuthLink } from "@/features/auth/components/auth-navigation";
import { CredentialForm } from "@/features/auth/components/credential-form";

export const metadata: Metadata = { title: "Forgot password" };

export default function ForgotPasswordPage() {
  return <AuthScreen title="Forgot your password?" description="Enter your email address to request a password reset link." icon="key" footer={<AuthLink href="/login" className="font-medium text-primary underline-offset-4 hover:underline">Back to log in</AuthLink>}>
    <CredentialForm kind="forgot-password" />
  </AuthScreen>;
}
