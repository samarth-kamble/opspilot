import { linkValueSchema } from "@/features/auth/schemas/auth";

export const invitationPath = "/invitations/accept";
const key = "opspilot.pending-invitation";
const lifetime = 30 * 60 * 1000;
type PendingInvitation = { token: string; expiresAt: number };
let pending: PendingInvitation | null = null;

export function savePendingInvitation(token: string) {
  if (!linkValueSchema.safeParse(token).success) return;
  pending = { token, expiresAt: Date.now() + lifetime };
  try {
    // Preserve the single-use invitation across a same-tab OAuth round trip.
    window.sessionStorage.setItem(key, JSON.stringify(pending));
  } catch { /* In-memory fallback for client navigation. */ }
}

export function getPendingInvitation() {
  if (typeof window === "undefined") return null;
  try {
    const saved = window.sessionStorage.getItem(key);
    if (saved) pending = JSON.parse(saved);
  } catch { /* Unavailable tab storage does not block the in-memory flow. */ }
  if (!pending || !linkValueSchema.safeParse(pending.token).success ||
      !Number.isFinite(pending.expiresAt) || pending.expiresAt <= Date.now() ||
      pending.expiresAt > Date.now() + lifetime) {
    if (pending) clearPendingInvitation();
    return null;
  }
  return pending.token;
}

export function clearPendingInvitation() {
  pending = null;
  try { window.sessionStorage.removeItem(key); } catch { /* Best effort. */ }
}
