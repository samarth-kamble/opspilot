import type { Metadata } from "next";
import { InvitationScreen } from "@/features/invitations/components/invitation-screen";

export const metadata: Metadata = { title: "Workspace invitation" };

export default function Page() {
  return <InvitationScreen />;
}
