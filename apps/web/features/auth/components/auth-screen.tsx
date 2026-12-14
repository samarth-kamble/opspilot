import type { ReactNode } from "react";
import { CircleCheck, CircleX, KeyRound, LockKeyhole, Mail } from "lucide-react";

const icons = { mail: Mail, lock: LockKeyhole, key: KeyRound, success: CircleCheck, error: CircleX };

export function AuthScreen({ title, titleDetail, description, icon, children, footer }: {
  title: string;
  titleDetail?: string;
  description?: string;
  icon?: keyof typeof icons;
  children: ReactNode;
  footer?: ReactNode;
}) {
  const Icon = icon ? icons[icon] : null;
  return (
    <div className="space-y-5">
      <header className="text-center">
        {Icon && <div className="mx-auto mb-4 flex size-11 items-center justify-center rounded-lg border border-border bg-muted text-foreground">
          <Icon className="size-5" aria-hidden="true" />
        </div>}
        <h1 id="auth-heading" tabIndex={-1} className="mx-auto text-2xl leading-tight font-semibold tracking-tight text-balance text-foreground focus-visible:outline-none sm:text-[1.625rem]">
          {title}
          {titleDetail && <>{" "}<span className="mt-1 block text-sm font-normal tracking-normal text-muted-foreground">{titleDetail}</span></>}
        </h1>
        {description && <p className="mx-auto mt-3 max-w-xs text-sm leading-6 text-muted-foreground">{description}</p>}
      </header>
      {children}
      {footer && <div className="text-center text-sm text-muted-foreground">{footer}</div>}
    </div>
  );
}
