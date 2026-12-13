"use client";

import { useRef, useState } from "react";
import { apiConfig } from "@/config/api";
import { rememberDestination } from "@/lib/auth/navigation";
import { useAuthStore } from "@/stores/auth-store";
import { clearConnectionFlow } from "@/features/account/oauth-flow";

import { Button } from "@/components/ui/button";
import { Separator } from "@/components/ui/separator";

export function SocialButtons() {
  const [provider, setProvider] = useState<string>();
  const starting = useRef(false);
  const status = useAuthStore((state) => state.status);
  const unavailable = !apiConfig.oauth.google && !apiConfig.oauth.github;
  function start(name: 'google' | 'github') {
    if (starting.current || !apiConfig.oauth[name]) return false;
    starting.current = true; setProvider(name); clearConnectionFlow(); rememberDestination();
    return true;
  }
  return (
    <div className="space-y-4">
      <div className="grid gap-2">
        <Button nativeButton={false} variant="outline" className="h-11 gap-2" disabled={!apiConfig.oauth.google || !!provider || status === "checking"} title={!apiConfig.oauth.google ? "Google sign-in is unavailable" : undefined} render={<a href={apiConfig.oauth.google ? `${apiConfig.baseUrl}/api/v1/auth/oauth/google/authorize` : undefined} />} onClick={(event) => { if (!start("google")) event.preventDefault(); }}>
          <svg viewBox="0 0 24 24" className="size-4" aria-hidden="true" fill="currentColor">
            <path d="M21.6 12.2c0-.7-.1-1.4-.2-2.1H12v4h5.4a4.6 4.6 0 0 1-2 3v2.5h3.2c1.9-1.8 3-4.3 3-7.4ZM12 22c2.7 0 5-.9 6.6-2.4l-3.2-2.5c-.9.6-2 .9-3.4.9-2.6 0-4.8-1.8-5.6-4.1H3.1v2.6A10 10 0 0 0 12 22ZM6.4 13.9a6 6 0 0 1 0-3.8V7.5H3.1a10 10 0 0 0 0 9l3.3-2.6ZM12 6c1.5 0 2.8.5 3.8 1.5l2.8-2.8A9.5 9.5 0 0 0 12 2a10 10 0 0 0-8.9 5.5l3.3 2.6C7.2 7.8 9.4 6 12 6Z" />
          </svg>
          Continue with Google
        </Button>
        <Button nativeButton={false} variant="outline" className="h-11 gap-2" disabled={!apiConfig.oauth.github || !!provider || status === "checking"} title={!apiConfig.oauth.github ? "GitHub sign-in is unavailable" : undefined} render={<a href={apiConfig.oauth.github ? `${apiConfig.baseUrl}/api/v1/auth/oauth/github/authorize` : undefined} />} onClick={(event) => { if (!start("github")) event.preventDefault(); }}>
          <svg viewBox="0 0 24 24" className="size-4" aria-hidden="true" fill="currentColor">
            <path d="M12 .8a11.2 11.2 0 0 0-3.5 21.8c.6.1.8-.2.8-.5v-2.1c-3.3.7-4-1.4-4-1.4-.5-1.3-1.3-1.7-1.3-1.7-1.1-.8.1-.8.1-.8 1.2.1 1.8 1.2 1.8 1.2 1.1 1.8 2.8 1.3 3.4 1 .1-.8.4-1.3.8-1.6-2.7-.3-5.5-1.3-5.5-5.9 0-1.3.5-2.4 1.2-3.2-.1-.3-.5-1.5.1-3.2 0 0 1-.3 3.3 1.2a11.5 11.5 0 0 1 6 0c2.3-1.5 3.3-1.2 3.3-1.2.6 1.7.2 2.9.1 3.2.8.8 1.2 1.9 1.2 3.2 0 4.6-2.8 5.6-5.5 5.9.4.4.8 1.1.8 2.2v3.2c0 .3.2.6.8.5A11.2 11.2 0 0 0 12 .8Z" />
          </svg> Continue with GitHub
        </Button>
      </div>
      {unavailable && <p className="text-center text-xs text-muted-foreground">Provider sign-in is currently unavailable.</p>}
      <div className="flex items-center gap-3" aria-hidden="true">
        <Separator className="flex-1" />
        <span className="text-xs text-muted-foreground">or continue with email</span>
        <Separator className="flex-1" />
      </div>
    </div>
  );
}
