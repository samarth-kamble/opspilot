"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { toast } from "sonner";
import { ArrowRight } from "lucide-react";
import { OnboardingPanel } from "@/components/layouts/onboarding-panel";
import { Button } from "@/components/ui/button";
import { Spinner } from "@/components/ui/spinner";
import { useLinkFragment } from "@/features/auth/hooks/use-link-fragment";
import { useAuthStore } from "@/stores/auth-store";
import { SessionScopeError, toApiError } from "@/lib/api/errors";
import { clearPendingInvitation, getPendingInvitation, invitationPath, savePendingInvitation } from "@/lib/auth/pending-invitation";
import { useInvitationResponse } from "../hooks/use-invitation-response";

type InvitationStatus = "loading" | "sign-in" | "verification" | "invalid" | "ready" | "error";

const headings: Record<InvitationStatus, string> = {
  loading: "Workspace invitation",
  "sign-in": "Sign in to respond",
  verification: "Verify your email",
  invalid: "This invitation can’t be used",
  ready: "Workspace invitation",
  error: "Couldn’t respond to this invitation",
};

export function InvitationContent({
  status,
  onAccept,
  onDecline,
  working,
  failure,
}: {
  status: InvitationStatus;
  onAccept?: () => void;
  onDecline?: () => void;
  working?: boolean;
  failure?: string;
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
      {status === "error" && <p role="alert" className="text-sm text-critical">{failure}</p>}
      {status === "sign-in" && (
        <>
          <div className="border-t border-border pt-4">
            <Button nativeButton={false} className="h-10 w-full" render={<Link href={`/login?next=${invitationPath}`} />}>
              Log in <ArrowRight aria-hidden="true" />
            </Button>
          </div>
        </>
      )}
      {status === "verification" && (
        <>
          <p className="text-sm text-muted-foreground">Verify the email address that received this invitation.</p>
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
            <Button type="button" className="h-10 flex-1" onClick={onAccept} disabled={working}>Accept invitation</Button>
            <Button type="button" className="h-10 flex-1" variant="outline" onClick={onDecline} disabled={working}>Decline</Button>
          </div>
          {working && <p role="status" className="text-sm text-muted-foreground">Sending your response…</p>}
        </div>
      )}
    </OnboardingPanel>
  );
}

export function InvitationScreen() {
  const { state: link } = useLinkFragment("token");
  const status = useAuthStore((state) => state.status);
  const user = useAuthStore((state) => state.user);
  const router = useRouter();
  const response = useInvitationResponse();
  const locked = useRef(false);
  const [invalid, setInvalid] = useState(false);
  const [failure, setFailure] = useState<string | undefined>();
  useEffect(() => {
    if (link.status === "ready") savePendingInvitation(link.value);
    else if (link.status === "invalid") clearPendingInvitation();
  }, [link]);

  async function respond(action: "accept" | "reject") {
    if (locked.current) return;
    locked.current = true;
    setFailure(undefined);
    try {
      await response.mutateAsync(action);
      clearPendingInvitation();
      toast.success(action === "accept" ? "Invitation accepted." : "Invitation declined.", {
        id: "invitation-response",
      });
      router.replace("/organizations");
    } catch (error) {
      const problem = toApiError(error);
      if (!(problem instanceof SessionScopeError) && [400, 404, 409].includes(problem.status)) {
        clearPendingInvitation();
        setInvalid(true);
      } else {
        setFailure(problem.status === 403
          ? "Check that you’re signed in with the email address that received this invitation."
          : problem.message);
      }
      locked.current = false;
    }
  }

  // The link format can be checked locally. Validity and expiry require the server.
  if (link.status === "loading") return <InvitationContent status="loading" />;
  if (invalid || (link.status !== "ready" && (link.status !== "missing" || !getPendingInvitation()))) {
    return <InvitationContent status="invalid" />;
  }
  if (status === "checking") return <InvitationContent status="loading" />;
  if (status !== "authenticated" || !user) return <InvitationContent status="sign-in" />;
  if (!user.emailVerified) return <InvitationContent status="verification" />;
  return <InvitationContent status={failure ? "error" : "ready"} failure={failure}
    working={response.isPending || response.isSuccess}
    onAccept={() => void respond("accept")} onDecline={() => void respond("reject")} />;
}
