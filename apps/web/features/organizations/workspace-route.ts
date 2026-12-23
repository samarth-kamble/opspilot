import { accountSettingsLinks, mergedAccountSections } from "@/features/account/routes";
import type { Organization } from "./types/contracts";

export type WorkspacePath = `/workspace/${string}`;

export function workspacePath(slug: string): WorkspacePath {
  return `/workspace/${encodeURIComponent(slug)}`;
}

export const workspaceSettingsSections = [
  { label: "Members", section: "members" },
  { label: "Invitations", section: "invitations" },
  { label: "Integrations", section: "integrations" },
  ...accountSettingsLinks,
] as const;

export const incidentSections = [
  { label: "Overview", section: "" },
  { label: "Timeline", section: "timeline" },
  { label: "Alerts", section: "alerts" },
] as const;

export const workspaceServiceSections = [
  { label: "Overview", section: "" },
  { label: "Health History", section: "history" },
  { label: "Settings", section: "settings" },
] as const;

export function isResourceId(value: string) {
  return /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(value);
}

export function isWorkspacePath(path: string): path is WorkspacePath {
  const segments = path.split("/");
  const slug = segments[2] ?? "";
  if (segments[0] !== "" || segments[1] !== "workspace" || slug.length > 100 ||
      !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(slug)) return false;
  if (segments[3] === "alerts") {
    return segments.length === 4 || (segments.length === 5 && isResourceId(segments[4]));
  }
  if (segments[3] === "services" || segments[3] === "incidents") {
    const sections = segments[3] === "services" ? workspaceServiceSections : incidentSections;
    return segments.length === 4 || (isResourceId(segments[4] ?? "") &&
      (segments.length === 5 || (segments.length === 6 &&
        sections.some(({ section }) => section && section === segments[5]))));
  }
  return segments.length === 3 || (segments[3] === "settings" &&
    (segments.length === 4 || (segments.length === 5 &&
      (workspaceSettingsSections.some(({ section }) => section === segments[4]) ||
        Object.hasOwn(mergedAccountSections, segments[4])))));
}

export function activeWorkspace(
  organizations: readonly Organization[],
  active: { id: string; role: string } | null,
) {
  if (!active) return undefined;
  return organizations.find((organization) => organization.id === active.id && organization.role === active.role);
}
