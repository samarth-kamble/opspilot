import type { Metadata } from "next";
import { OAuthCallbackScreen } from "@/features/auth/components/oauth-callback-screen";
export const metadata: Metadata = { title: "Completing sign-in" };

export default function OAuthCallbackPage() { return <OAuthCallbackScreen />; }
