import { getPendingInvitation, invitationPath } from "./pending-invitation";
import { isWorkspacePath } from "@/features/organizations/workspace-route";
import { isAccountSettingsPath } from "@/features/account/routes";

const destinations = new Set(["/login", "/verify-email", "/onboarding", "/organizations", "/workspace", invitationPath]);
const RETURN_KEY = "opspilot.oauth.return";
export function safeDestination(raw: string | null | undefined): string {
  if (
    !raw ||
    !raw.startsWith("/") ||
    raw.startsWith("//") ||
    /[\\\u0000-\u001f]/.test(raw)
  )
    return "/login";
  try {
    const url = new URL(raw, "https://opspilot.invalid");
    if (
      url.origin !== "https://opspilot.invalid" ||
      (!destinations.has(url.pathname) && !isWorkspacePath(url.pathname) && !isAccountSettingsPath(url.pathname))
    )
      return "/login";
    // Only the path is allowed; never retain link secrets.
    return url.pathname;
  } catch {
    return "/login";
  }
}
export function afterSignIn() {
  if (getPendingInvitation()) return invitationPath;
  return safeDestination(
    new URLSearchParams(window.location.search).get("next"),
  );
}
export function rememberDestination() {
  try {
    sessionStorage.setItem(RETURN_KEY, afterSignIn());
  } catch {
    /* Safe default when preferences cannot be saved. */
  }
}
export function takeDestination() {
  try {
    const destination = safeDestination(sessionStorage.getItem(RETURN_KEY));
    sessionStorage.removeItem(RETURN_KEY);
    return getPendingInvitation() ? invitationPath : destination;
  } catch {
    return getPendingInvitation() ? invitationPath : "/login";
  }
}
