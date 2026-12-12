import type { ReactNode } from "react";
import { CircleAlert, Info } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

export function AuthMessage({ children, error = false }: { children: ReactNode; error?: boolean }) {
  const Icon = error ? CircleAlert : Info;
  return (
    <Alert role={error ? "alert" : "status"} className={error ? "border-critical/40 text-critical" : "text-muted-foreground"}>
      <Icon aria-hidden="true" />
      <AlertTitle>{error ? "Check the details" : "UI preview"}</AlertTitle>
      <AlertDescription className="text-inherit">{children}</AlertDescription>
    </Alert>
  );
}
