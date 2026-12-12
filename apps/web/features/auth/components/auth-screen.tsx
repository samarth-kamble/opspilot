import type { ReactNode } from "react";
import { CircleCheck, CircleX, KeyRound, LockKeyhole, Mail, UserRound } from "lucide-react";

const icons = { user: UserRound, mail: Mail, lock: LockKeyhole, key: KeyRound, success: CircleCheck, error: CircleX };

export function AuthScreen({ title, description, icon = "user", children, footer }: {
  title: string;
  description?: string;
  icon?: keyof typeof icons;
  children: ReactNode;
  footer?: ReactNode;
}) {
  const Icon = icons[icon];
  return (
    <div className="space-y-5">
      <header className="text-center">
        <div className="mx-auto mb-4 flex size-11 items-center justify-center rounded-lg border border-border bg-muted text-foreground">
          <Icon className="size-5" aria-hidden="true" />
        </div>
        <h1 id="auth-heading" tabIndex={-1} className="text-2xl leading-tight font-medium tracking-tight text-foreground">{title}</h1>
        {description && <p className="mx-auto mt-3 max-w-xs text-sm leading-6 text-muted-foreground">{description}</p>}
      </header>
      {children}
      {footer && <div className="text-center text-sm text-muted-foreground">{footer}</div>}
    </div>
  );
}
