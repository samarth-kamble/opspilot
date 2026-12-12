const destinations = new Set(["/login", "/verify-email"]);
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
      !destinations.has(url.pathname)
    )
      return "/login";
    // Neither current destination requires query parameters; never retain link secrets.
    return url.pathname;
  } catch {
    return "/login";
  }
}
export function afterSignIn() {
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
    return destination;
  } catch {
    return "/login";
  }
}
