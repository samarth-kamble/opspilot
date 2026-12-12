"use client";

import { useEffect, useRef } from "react";
import { useRouter } from "next/navigation";
import { LoaderCircle } from "lucide-react";
import { takeDestination } from "@/lib/auth/navigation";
import { useLinkFragment } from "../hooks/use-link-fragment";
import { useOAuthExchange } from "../hooks/use-auth-mutations";
import { AuthLink } from "./auth-navigation";
import { AuthMessage } from "./auth-message";
import { AuthScreen } from "./auth-screen";

export function OAuthCallbackScreen() {
  const { state: link, clear } = useLinkFragment('code');
  const started = useRef(false);
  const router = useRouter();
  const exchange = useOAuthExchange();
  const complete = exchange.mutate;
  useEffect(() => {
    if (link.status === 'ready' && !started.current) {
      started.current = true;
      complete({ code: link.value }, { onSuccess: () => router.replace(takeDestination()), onSettled: clear });
    }
  }, [link, clear, complete, router]);
  const failed = link.status === 'invalid' || link.status === 'missing' || link.status === 'cancelled' || !!exchange.error;
  return <AuthScreen title={failed ? (link.status === 'cancelled' ? 'Sign-in cancelled' : 'Sign-in could not be completed') : 'Completing sign-in'} icon={failed ? 'error' : 'key'}
    footer={failed && <AuthLink href="/login" className="font-medium text-primary underline-offset-4 hover:underline">Try logging in again</AuthLink>}>
    {failed ? <AuthMessage error>{exchange.error?.message || (link.status === 'cancelled' ? 'You can try again when you’re ready.' : 'This sign-in link has expired or cannot be used.')}</AuthMessage>
      : <div role="status" className="flex items-center justify-center gap-3 text-sm text-muted-foreground"><LoaderCircle className="size-4 motion-safe:animate-spin" aria-hidden="true" /> Please wait…</div>}
  </AuthScreen>;
}
