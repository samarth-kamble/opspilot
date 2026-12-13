export const accountSettingsLinks = [
  { label: "Account", section: "account", href: "/account/profile" },
  { label: "Security", section: "security", href: "/account/security" },
  { label: "Sessions", section: "sessions", href: "/account/sessions" },
  { label: "Connections", section: "connections", href: "/account/connections" },
  { label: "Appearance", section: "appearance", href: "/account/appearance" },
] as const;

export type AccountSettingsPath = typeof accountSettingsLinks[number]["href"];

export function isAccountSettingsPath(path: string): path is AccountSettingsPath {
  return accountSettingsLinks.some(({ href }) => href === path);
}
