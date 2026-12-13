"use client";

import { useEffect, useRef, useState, useSyncExternalStore } from "react";
import { useRouter } from "next/navigation";
import { LoaderCircle } from "lucide-react";
import { useQueryClient } from "@tanstack/react-query";
import { toApiError } from "@/lib/api/errors";
import { clearConnectionFlow, completeConnectionFlow, readConnectionFlow } from "@/features/account/oauth-flow";
import { accountConnectionsKey } from "@/features/account/hooks/use-account-management";
import { takeDestination } from "@/lib/auth/navigation";
import { useLinkFragment } from "../hooks/use-link-fragment";
import { useOAuthExchange } from "../hooks/use-auth-mutations";
import { AuthLink } from "./auth-navigation";
import { AuthMessage } from "./auth-message";
import { AuthScreen } from "./auth-screen";

const subscribe = () => () => {};
const hasManagementFlow = () => !!readConnectionFlow();

export function OAuthCallbackScreen() {
  const { state: link, clear } = useLinkFragment('code');
  const started = useRef(false);
  const router = useRouter();
  const exchange = useOAuthExchange();
  const queryClient = useQueryClient();
  const management = useSyncExternalStore(subscribe, hasManagementFlow, () => false);
  const [managementError, setManagementError] = useState("");
  const complete = exchange.mutate;
  useEffect(() => {
    if (link.status === 'ready' && !started.current) {
      started.current = true;
      const flow = readConnectionFlow();
      if (flow) {
        const code = link.value;
        clear();
        void completeConnectionFlow(code, flow).then(() => {
          clearConnectionFlow();
          void queryClient.invalidateQueries({ queryKey: accountConnectionsKey });
          router.replace("/account/connections");
        }).catch((error) => {
          setManagementError(toApiError(error).message);
          clearConnectionFlow();
        });
        return;
      }
      complete({ code: link.value }, { onSuccess: () => router.replace(takeDestination()), onSettled: clear });
    }
  }, [link, clear, complete, router, queryClient]);
  if (management || managementError) {
    const failed = !!managementError || ["invalid", "missing", "cancelled"].includes(link.status);
    return <AuthScreen title={failed ? "Couldn’t complete the connection request" : "Completing connection request"} icon={failed ? "error" : "key"}
      footer={failed && <AuthLink href="/account/connections" onClick={clearConnectionFlow} className="font-medium text-primary underline-offset-4 hover:underline">Back to connections</AuthLink>}>
      {failed ? <AuthMessage error>{managementError || "This request was cancelled or has expired."}</AuthMessage>
        : <p role="status" className="text-center text-sm text-muted-foreground">Please wait…</p>}
    </AuthScreen>;
  }
  const failed = link.status === 'invalid' || link.status === 'missing' || link.status === 'cancelled' || !!exchange.error;
  return <AuthScreen title={failed ? (link.status === 'cancelled' ? 'Sign-in cancelled' : 'Sign-in could not be completed') : 'Completing sign-in'} icon={failed ? 'error' : 'key'}
    footer={failed && <AuthLink href="/login" className="font-medium text-primary underline-offset-4 hover:underline">Try logging in again</AuthLink>}>
    {failed ? <AuthMessage error>{exchange.error?.message || (link.status === 'cancelled' ? 'You can try again when you’re ready.' : 'This sign-in link has expired or cannot be used.')}</AuthMessage>
      : <div role="status" className="flex items-center justify-center gap-3 text-sm text-muted-foreground"><LoaderCircle className="size-4 motion-safe:animate-spin" aria-hidden="true" /> Please wait…</div>}
  </AuthScreen>;
}
