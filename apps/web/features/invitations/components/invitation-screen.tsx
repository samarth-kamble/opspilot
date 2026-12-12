"use client";

import Link from "next/link";
import { ArrowRight } from "lucide-react";
import { OnboardingPanel } from "@/components/layouts/onboarding-panel";
import { Button } from "@/components/ui/button";
import { Spinner } from "@/components/ui/spinner";
import { useLinkFragment } from "@/features/auth/hooks/use-link-fragment";
import { useAuthStore } from "@/stores/auth-store";

type InvitationStatus = "loading" | "sign-in" | "verification" | "invalid" | "ready" | "error";

const headings: Record<InvitationStatus, string> = {
  loading: "Workspace invitation",
  "sign-in": "Sign in to respond",
  verification: "Verify your email",
  invalid: "This invitation can’t be used",
  ready: "Workspace invitation",
  error: "Couldn’t accept this invitation",
};

export function InvitationContent({
  status,
  onAccept,
  onDecline,
}: {
  status: InvitationStatus;
  onAccept?: () => void;
  onDecline?: () => void;
}) {
  return (
    <OnboardingPanel className="space-y-6" aria-labelledby="workspace-invitation">
      <h1 id="workspace-invitation" className="text-3xl leading-tight font-semibold tracking-tight text-balance sm:text-4xl">{headings[status]}</h1>
      {status === "loading" && (
        <p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
          <Spinner aria-hidden="true" /> Checking your invitation…
        </p>
      )}
      {status === "invalid" && <p className="text-sm text-muted-foreground">Open the link in your invitation email or ask for a new invitation.</p>}
      {status === "error" && <p role="alert" className="text-sm text-critical">Try again or ask for a new invitation.</p>}
      {status === "sign-in" && (
        <>
          <p className="text-sm text-muted-foreground">Open the invitation email again after signing in.</p>
          <div className="border-t border-border pt-4">
            <Button nativeButton={false} className="h-10 w-full" render={<Link href="/login" />}>
              Log in <ArrowRight aria-hidden="true" />
            </Button>
          </div>
        </>
      )}
      {status === "verification" && (
        <>
          <p className="text-sm text-muted-foreground">Verify your email, then reopen the invitation.</p>
          <div className="border-t border-border pt-4">
            <Button nativeButton={false} className="h-10 w-full" render={<Link href="/verify-email" />}>
              Verify email <ArrowRight aria-hidden="true" />
            </Button>
          </div>
        </>
      )}
      {(status === "ready" || status === "error") && (
        <div className="space-y-2 border-t border-border pt-4">
          <div className="flex flex-col gap-2 sm:flex-row">
            <Button type="button" className="h-10 flex-1" onClick={onAccept} disabled={!onAccept}>Accept invitation</Button>
            <Button type="button" className="h-10 flex-1" variant="outline" onClick={onDecline} disabled={!onDecline}>Decline</Button>
          </div>
          {!onAccept && !onDecline && <p className="text-sm text-muted-foreground">Responding to invitations isn’t available yet.</p>}
        </div>
      )}
    </OnboardingPanel>
  );
}

export function InvitationScreen() {
  const { state: link } = useLinkFragment("token");
  const status = useAuthStore((state) => state.status);
  const user = useAuthStore((state) => state.user);

  // The link format can be checked locally. Validity and expiry require the server.
  if (link.status === "loading") return <InvitationContent status="loading" />;
  if (link.status !== "ready") return <InvitationContent status="invalid" />;
  if (status === "checking") return <InvitationContent status="loading" />;
  if (status !== "authenticated" || !user) return <InvitationContent status="sign-in" />;
  return <InvitationContent status={user.emailVerified ? "ready" : "verification"} />;
}
