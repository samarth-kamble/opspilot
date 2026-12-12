import type { ReactNode } from "react";

import { Logo } from "@/components/brand/logo";
import { InfrastructureVisual } from "@/components/brand/infrastructure-visual";
import { ThemeToggle } from "@/components/shared/theme-toggle";

export function AuthLayout({ children, headerAction }: { children: ReactNode; headerAction: ReactNode }) {
  return (
    <main data-auth-shell className="flex min-h-dvh items-center justify-center bg-muted p-1 lg:h-dvh">
      <a href="#auth-content" className="sr-only z-50 rounded-md bg-background p-3 text-foreground focus:not-sr-only focus:absolute focus:left-8 focus:top-8">Skip to authentication form</a>
      <div className="grid min-h-[calc(100dvh-0.5rem)] min-w-0 w-full rounded-md border-2 border-border bg-background lg:h-[calc(100dvh-0.5rem)] lg:min-h-0 lg:grid-cols-2 lg:grid-rows-[minmax(0,1fr)]">
        <section className="flex min-w-0 flex-col px-6 py-5 sm:px-10 sm:py-7 lg:min-h-0 lg:grid lg:grid-rows-[auto_minmax(0,1fr)_auto] xl:px-12" aria-label="OpsPilot authentication">
          <header className="flex min-h-10 shrink-0 flex-wrap items-center justify-between gap-x-4 gap-y-3">
            <Logo />
            {headerAction}
          </header>
          <div id="auth-content" className="flex min-w-0 flex-1 flex-col items-center py-6 lg:min-h-0 lg:overflow-y-auto lg:scroll-py-2 lg:px-1 lg:py-2">
            <div className="my-auto min-w-0 w-full max-w-[360px] shrink-0">{children}</div>
          </div>
          <footer className="flex shrink-0 items-center justify-between gap-4 text-xs text-muted-foreground">
            <span>© OpsPilot</span>
            <ThemeToggle />
          </footer>
        </section>
        <aside className="dark hidden min-h-0 min-w-0 flex-col justify-between overflow-y-auto bg-background px-8 py-9 text-foreground lg:flex lg:rounded-r-[calc(var(--radius-md)-2px)] xl:px-12 xl:py-12" aria-label="About OpsPilot">
          <div>
            <p className="mb-6 font-mono text-xs tracking-widest text-muted-foreground">OPSPILOT / ENGINEERING SYSTEMS</p>
            <h2 className="max-w-md text-[clamp(1.75rem,2.5vw,2.5rem)] leading-[1.15] font-medium tracking-tight">Distributed systems.<br />Clear boundaries.</h2>
            <p className="mt-5 max-w-xs text-sm leading-6 text-muted-foreground">An incident management platform for engineering and DevOps teams.</p>
          </div>
          <div className="relative -mx-4 my-8 min-h-0 flex-1 xl:-mx-6"><InfrastructureVisual /></div>
          <div className="border-t border-border pt-6">
            <p className="text-sm text-foreground">A foundation for the work ahead.</p>
            <p className="mt-2 max-w-sm text-xs leading-5 text-muted-foreground">Platform features are in active development. The diagram above is conceptual, not live system status.</p>
          </div>
        </aside>
      </div>
    </main>
  );
}
