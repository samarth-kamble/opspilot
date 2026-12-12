import type { Metadata } from "next";
import { AuthScreen } from "@/features/auth/components/auth-screen";
import { AuthLink } from "@/features/auth/components/auth-navigation";
import { CredentialForm } from "@/features/auth/components/credential-form";
import { SocialButtons } from "@/features/auth/components/social-buttons";

export const metadata: Metadata = { title: "Create account" };

export default function RegisterPage() {
  return <AuthScreen title="Create your OpsPilot account" description="Start with your name, email and a strong password." footer={<>Already have an account? <AuthLink href="/login" className="font-medium text-primary underline-offset-4 hover:underline">Log in</AuthLink></>}>
    <SocialButtons />
    <CredentialForm kind="register" />
  </AuthScreen>;
}
