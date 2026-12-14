export const accountSettingsLinks = [
  { label: "Account", section: "account", href: "/account/profile" },
  { label: "Security", section: "security", href: "/account/security" },
  { label: "Session", section: "sessions", href: "/account/sessions" },
] as const;

export const mergedAccountSections = { connections: "security", appearance: "account" } as const;

export type AccountSettingsPath = typeof accountSettingsLinks[number]["href"] | `/account/${keyof typeof mergedAccountSections}`;

export function isAccountSettingsPath(path: string): path is AccountSettingsPath {
  return accountSettingsLinks.some(({ href }) => href === path) ||
    (path.startsWith("/account/") && Object.hasOwn(mergedAccountSections, path.slice("/account/".length)));
}
