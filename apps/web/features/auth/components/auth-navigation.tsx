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

/** Capture only the content slot; the route-group layout and branding stay mounted. */
export function AuthNavigationProvider({ children }: { children: ReactNode }) {
  const router = useRouter();
  const pathname = usePathname();
  const pending = useRef<{ path: string; finish: () => void } | null>(null);
  const active = useRef<ViewTransition | null>(null);

  useEffect(() => {
    if (pending.current?.path === pathname) {
      pending.current.finish();
      pending.current = null;
      document.getElementById("auth-heading")?.focus({ preventScroll: true });
    }
  }, [pathname]);

  useEffect(
    () => () => {
      pending.current?.finish();
      active.current?.skipTransition();
      delete document.documentElement.dataset.authTransition;
    },
    [],
  );

  function navigate(href: string) {
    if (href === pathname) return;
    if (
      !document.startViewTransition ||
      window.matchMedia("(prefers-reduced-motion: reduce)").matches
    ) {
      router.push(href);
      return;
    }
    pending.current?.finish();
    active.current?.skipTransition();
    document.documentElement.dataset.authTransition = "active";
    const transition = document.startViewTransition(
      () =>
        new Promise<void>((resolve) => {
          // A failed or interrupted navigation must not leave a frozen snapshot overlay.
          const timeout = window.setTimeout(resolve, 2000);
          pending.current = {
            path: href,
            finish: () => {
              window.clearTimeout(timeout);
              resolve();
            },
          };
          router.push(href);
        }),
    );
    active.current = transition;
    void transition.ready.catch(() => {
      /* Unsupported capture falls back to normal navigation. */
    });
    void transition.finished
      .catch(() => {})
      .finally(() => {
        if (active.current === transition) {
          delete document.documentElement.dataset.authTransition;
          active.current = null;
        }
      });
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
