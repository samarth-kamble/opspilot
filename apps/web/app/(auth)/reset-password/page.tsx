import type { Metadata } from "next";
import { ResetPasswordScreen } from "@/features/auth/components/reset-password-screen";
export const metadata: Metadata = { title: "Reset password" };

export default function ResetPasswordPage() { return <ResetPasswordScreen />; }
