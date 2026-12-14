import type { ReactNode } from "react";
import { Logo } from "@/components/brand/logo";

export function OnboardingLayout({ children }: { children: ReactNode }) {
  return (
    <div className="flex min-h-dvh flex-col bg-background text-foreground">
      <header className="border-b border-border">
        <div className="flex w-full items-center justify-between px-4 py-4 sm:px-8 xl:px-12">
          <Logo className="rounded-md focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background" />
        </div>
      </header>
      <main className="flex w-full flex-1 flex-col items-center justify-center px-4 py-8 sm:px-8 sm:py-12 xl:px-12">
        {children}
      </main>
    </div>
  );
}
