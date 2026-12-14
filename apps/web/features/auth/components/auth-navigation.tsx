"use client";

import Link from "next/link";
import { useAuthStore } from "@/stores/auth-store";
import { Button } from "@/components/ui/button";
import { usePathname, useRouter } from "next/navigation";
import {
  createContext,
  useContext,
  useEffect,
  useRef,
  type ComponentProps,
  type ReactNode,
} from "react";

const Navigation = createContext<((href: string) => void) | null>(null);

export function AuthNavigationProvider({ children }: { children: ReactNode }) {
  const router = useRouter();
  const pathname = usePathname();
  const pending = useRef<string | null>(null);

  useEffect(() => {
    if (pending.current !== pathname) return;
    pending.current = null;
    const content = document.getElementById("auth-content");
    if (content) content.scrollTop = 0;
    document.getElementById("auth-heading")?.focus({ preventScroll: true });
  }, [pathname]);

  function navigate(href: string) {
    if (href === pathname) return;
    pending.current = href;
    router.push(href);
  }

  return <Navigation.Provider value={navigate}>{children}</Navigation.Provider>;
}

export function AuthLink({
  href,
  children,
  ...props
}: Omit<ComponentProps<typeof Link>, "href"> & {
  href: string;
  children?: ReactNode;
}) {
  const navigate = useContext(Navigation);
  return (
    <Link
      {...props}
      href={href}
      onNavigate={(event) => {
        if (navigate) {
          event.preventDefault();
          navigate(href);
        }
      }}
    >
      {children}
    </Link>
  );
}

export function useAuthNavigate() {
  return useContext(Navigation);
}

export function AuthHeaderAction() {
  const registration = usePathname() === "/register";
  const authenticated = useAuthStore(
    (state) => state.status === "authenticated",
  );
  if (authenticated) return null;
  return (
    <div className="flex items-center gap-2 text-xs">
      <span className="hidden text-muted-foreground sm:inline">
        {registration ? "Already have an account?" : "New to OpsPilot?"}
      </span>
      <Button
        variant="outline"
        nativeButton={false}
        render={<AuthLink href={registration ? "/login" : "/register"} />}
        className="h-8 text-xs"
      >
        {registration ? "Log in" : "Create account"}
      </Button>
    </div>
  );
}
