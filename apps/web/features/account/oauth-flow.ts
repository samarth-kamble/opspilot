import { z } from "zod";
import { ApiError } from "@/lib/api/errors";
import { getSessionManager } from "@/lib/auth/session";
import { tokenClaims, useAuthStore } from "@/stores/auth-store";
import { exchangeConnection, type ReauthenticationProof } from "./api/connections";

const key = "opspilot.connection-flow";
const flowSchema = z.object({
  mode: z.enum(["reauth", "link"]), user: z.uuid(), family: z.uuid(), deadline: z.number(),
});
type Flow = z.infer<typeof flowSchema>;
function currentSession() {
  const state = useAuthStore.getState();
  const claims = state.accessToken ? tokenClaims(state.accessToken) : {};
  return state.status === "authenticated" && state.user && typeof claims.sid === "string"
    ? { user: state.user.id, family: claims.sid } : null;
}

export function readConnectionFlow() {
  try {
    const result = flowSchema.safeParse(JSON.parse(window.sessionStorage.getItem(key) ?? "null"));
    if (result.success) return result.data;
  } catch { /* Storage can be unavailable. */ }
  return null;
}

export function clearConnectionFlow() {
  try { window.sessionStorage.removeItem(key); } catch { /* Best effort. */ }
}

export function openConnectionProvider(target: string, mode: Flow["mode"]) {
  const session = currentSession();
  if (!session) throw new ApiError("Log in again to manage connections.", 401);
  try {
    // Only routing metadata survives the redirect. Proofs and codes stay in memory.
    window.sessionStorage.setItem(key, JSON.stringify({ ...session, mode, deadline: Date.now() + 600_000 }));
  } catch {
    throw new ApiError("Can’t open this sign-in flow in this browser.", 400);
  }
  window.location.assign(target);
}

let grant: { token: string; deadline: number; user: string; family: string } | null = null;
useAuthStore.subscribe((state, previous) => {
  if (state.status === "anonymous" || state.user?.id !== previous.user?.id) grant = null;
});

function currentGrant() {
  const session = currentSession();
  if (grant && session && grant.deadline > Date.now() &&
      grant.user === session.user && grant.family === session.family) return grant;
  return null;
}
export function hasConnectionProof() { return !!currentGrant(); }
export function takeConnectionProof() {
  const token = currentGrant()?.token;
  grant = null;
  return token;
}
export async function completeConnectionFlow(code: string, flow: Flow) {
  await getSessionManager().token();
  const matches = () => {
    const session = currentSession();
    return session?.user === flow.user && session.family === flow.family;
  };
  if (!matches() || flow.deadline <= Date.now()) throw new ApiError("Your session changed. Please try again.", 409);
  const result = await exchangeConnection(code, flow.mode);
  if (!matches()) throw new ApiError("Your session changed. Please try again.", 409);
  if (result.mode === "reauth") saveProof(result.proof, flow);
  return result;
}
function saveProof(proof: ReauthenticationProof, flow: Flow) {
  grant = { token: proof.reauthenticationToken, deadline: Date.now() + proof.expiresIn * 1000, user: flow.user, family: flow.family };
}
