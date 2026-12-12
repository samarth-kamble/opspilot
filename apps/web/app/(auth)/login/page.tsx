import type { Metadata } from "next";
import { AuthEntryScreen } from "@/features/auth/components/auth-entry-screen";

export const metadata: Metadata = { title: "Log in" };
export default function Page() { return <AuthEntryScreen kind="login" />; }
