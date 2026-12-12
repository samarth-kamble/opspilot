import type { Metadata } from "next";
import { AuthEntryScreen } from "@/features/auth/components/auth-entry-screen";

export const metadata: Metadata = { title: "Create account" };
export default function Page() { return <AuthEntryScreen kind="register" />; }
