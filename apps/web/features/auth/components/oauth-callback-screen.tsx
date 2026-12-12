"use client";

import { useState } from "react";
import { LoaderCircle } from "lucide-react";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { AuthLink } from "./auth-navigation";
import { AuthScreen } from "./auth-screen";
import { PreviewStateSelect } from "./preview-state-select";

export function OAuthCallbackScreen() {
  const [view, setView] = useState<"completing" | "error">("completing");
  return (
    <AuthScreen
      title={view === "completing" ? "Completing sign-in" : "Sign-in could not be completed"}
      description={view === "completing" ? "This is the provider callback screen preview." : "The provider may have cancelled the request, or the sign-in link may have expired."}
      icon={view === "completing" ? "key" : "error"}
      footer={<AuthLink href="/login" className="font-medium text-primary underline-offset-4 hover:underline">Back to log in</AuthLink>}
    >
      <Alert role="status" className="text-muted-foreground">
        {view === "completing" && <LoaderCircle className="mt-1 size-4 shrink-0 motion-safe:animate-spin" aria-hidden="true" />}
        <AlertTitle>UI preview</AlertTitle>
        <AlertDescription>Callback handling is not connected. No authorization code is processed and no session is created.</AlertDescription>
      </Alert>
      {view === "error" && <Button variant="outline" className="h-11 w-full" onClick={() => setView("completing")}>Retry preview</Button>}
      <PreviewStateSelect value={view} onChange={setView} options={[{ value: "completing", label: "Completing" }, { value: "error", label: "Failure" }]} />
    </AuthScreen>
  );
}
