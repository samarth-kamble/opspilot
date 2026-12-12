"use client";

import type { ReactNode } from "react";
import { ThemeProvider } from "next-themes";

import { AuthProvider } from "./auth-provider";
import { QueryProvider } from "./query-provider";

import { TooltipProvider } from "@/components/ui/tooltip";

export function AppProviders({ children }: { children: ReactNode }) {
  return (
    <ThemeProvider
      attribute="class"
      defaultTheme="system"
      enableSystem
      enableColorScheme
      disableTransitionOnChange
      storageKey="opspilot-theme"
    >
      <QueryProvider><AuthProvider><TooltipProvider>{children}</TooltipProvider></AuthProvider></QueryProvider>
    </ThemeProvider>
  );
}
