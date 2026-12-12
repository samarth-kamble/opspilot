import type { ReactNode } from "react";
import { CircleAlert, Info } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

export function AuthMessage({ children, error = false, title }: { children: ReactNode; error?: boolean; title?: string }) {
  const Icon = error ? CircleAlert : Info;
  return (
    <Alert role={error ? "alert" : "status"} className={error ? "border-critical/40 text-critical" : "text-muted-foreground"}>
      <Icon aria-hidden="true" />
      <AlertTitle>{title ?? (error ? "Unable to continue" : "Check your inbox")}</AlertTitle>
      <AlertDescription className="text-inherit">{children}</AlertDescription>
    </Alert>
  );
}
