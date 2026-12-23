"use client";

import { useState } from "react";
import { Copy, Eye, EyeOff } from "lucide-react";
import { Button } from "@/components/ui/button";

// Mount only for an issued credential. Unmount and discard the response on dismissal.
export function TokenDisclosure({ token }: { token: string }) {
  const [visible, setVisible] = useState(false);
  const [feedback, setFeedback] = useState("");
  if (!token.trim()) return null;

  async function copy() {
    setFeedback("");
    try {
      await navigator.clipboard.writeText(token);
      setFeedback("Token copied.");
    } catch {
      setFeedback("Copy failed. Reveal the token and copy it manually.");
    }
  }

  return (
    <section aria-label="Integration token" className="space-y-3">
      <p className="font-medium">Save your integration token</p>
      <p className="text-sm text-muted-foreground">Store this token securely. You can’t retrieve it after closing this view.</p>
      <div className="rounded-md border bg-muted p-3">
        {visible ? <code className="text-sm break-all select-all">{token}</code>
          : <span aria-label="Token hidden" className="font-mono">••••••••••••</span>}
      </div>
      <div className="flex flex-wrap gap-2">
        <Button type="button" variant="outline" onClick={() => setVisible(!visible)}>
          {visible ? <EyeOff aria-hidden="true" /> : <Eye aria-hidden="true" />}
          {visible ? "Hide token" : "Reveal token"}
        </Button>
        <Button type="button" variant="outline" onClick={copy}><Copy aria-hidden="true" /> Copy token</Button>
      </div>
      <p role="status" className="text-sm">{feedback}</p>
    </section>
  );
}
