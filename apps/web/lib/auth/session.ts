import { apiConfig } from "@/config/api";
import { publicApi, cookieHeaders } from "@/lib/api/http";
import { useAuthStore } from "@/stores/auth-store";
import { clearPendingInvitation } from "./pending-invitation";
import {
  SessionManager,
  LOCK_NAME,
  SAFETY_KEY,
  type SessionPlatform,
} from "./session-manager";

let manager: SessionManager | undefined;
export function getSessionManager(): SessionManager {
  if (manager) return manager;
  let storage: Storage | null = null;
  try {
    storage = window.localStorage;
    storage.getItem(SAFETY_KEY);
  } catch {
    /* Restricted storage disables automatic rotation safely. */
  }
  let channel: BroadcastChannel | null = null;
  try {
    if (typeof BroadcastChannel !== "undefined")
      channel = new BroadcastChannel("opspilot.auth.v1");
  } catch {
    /* Use the non-rotating fallback. */
  }
  const platform: SessionPlatform = {
    storage,
    channel,
    lock:
      typeof navigator !== "undefined" && navigator.locks
        ? async (run) =>
            await navigator.locks.request(
              LOCK_NAME,
              { signal: AbortSignal.timeout(apiConfig.timeout + 5000) },
              run,
            )
        : null,
    listenStorage: (listener) => {
      const handler = (event: StorageEvent) => {
        if (event.key === SAFETY_KEY) listener();
      };
      window.addEventListener("storage", handler);
      return () => window.removeEventListener("storage", handler);
    },
  };
  manager = new SessionManager(
    useAuthStore,
    {
      refresh: async () =>
        (
          await publicApi.post(
            "/api/v1/auth/refresh",
            {},
            { headers: cookieHeaders },
          )
        ).data,
      logout: async () => {
        clearPendingInvitation();
        await publicApi.post(
          "/api/v1/auth/logout",
          {},
          { headers: cookieHeaders },
        );
      },
    },
    platform,
  );
  return manager;
}
