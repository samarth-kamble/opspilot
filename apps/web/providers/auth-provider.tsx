"use client";

import { useEffect, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { getSessionManager } from "@/lib/auth/session";
import { bindAuthCache } from "@/lib/auth/query-cache";
import { useAuthStore } from "@/stores/auth-store";

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  useEffect(() => {
    const stop = bindAuthCache(useAuthStore, queryClient);
    const manager = getSessionManager();
    let timer: ReturnType<typeof setTimeout> | undefined;
    const schedule = () => {
      clearTimeout(timer);
      const state = useAuthStore.getState();
      if (state.status === 'authenticated' && state.accessToken) {
        timer = setTimeout(() => { void manager.refresh(state.accessToken!).catch(() => {}); },
          Math.max(1000, state.expiresAt - Date.now() - 30000));
      }
    };
    const stopTimer = useAuthStore.subscribe(schedule);
    schedule();
    void manager.restore().catch(() => {});
    const visible = () => {
      const state = useAuthStore.getState();
      if (document.visibilityState === 'visible' && state.status === 'authenticated') void manager.token().catch(() => {});
    };
    document.addEventListener('visibilitychange', visible);
    return () => { stop(); stopTimer(); clearTimeout(timer); document.removeEventListener('visibilitychange', visible); };
  }, [queryClient]);
  return children;
}
