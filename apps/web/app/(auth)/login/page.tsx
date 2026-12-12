import type { Metadata } from "next";
import { AuthScreen } from "@/features/auth/components/auth-screen";
import { AuthLink } from "@/features/auth/components/auth-navigation";
import { CredentialForm } from "@/features/auth/components/credential-form";
import { SocialButtons } from "@/features/auth/components/social-buttons";

export const metadata: Metadata = { title: "Log in" };

export default function LoginPage() {
  return <AuthScreen title="Log in to OpsPilot" description="Enter your details to access your account." footer={<>New to OpsPilot? <AuthLink href="/register" className="font-medium text-primary underline-offset-4 hover:underline">Create an account</AuthLink></>}>
    <SocialButtons />
    <CredentialForm kind="login" />
  </AuthScreen>;
}
