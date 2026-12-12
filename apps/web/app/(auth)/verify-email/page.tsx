import type { Metadata } from "next";
import { VerificationScreen } from "@/features/auth/components/verification-screen";
export const metadata: Metadata = { title: "Verify email" };

export default function VerifyEmailPage() { return <VerificationScreen />; }
