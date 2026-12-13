import type { Organization } from "./types/contracts";

export type WorkspacePath = `/workspace/${string}`;

export function workspacePath(slug: string): WorkspacePath {
  return `/workspace/${encodeURIComponent(slug)}`;
}

export function isWorkspacePath(path: string): path is WorkspacePath {
  return /^\/workspace\/(?=[a-z0-9-]{1,100}$)[a-z0-9]+(?:-[a-z0-9]+)*$/.test(path);
}

export function activeWorkspace(
  organizations: readonly Organization[],
  active: { id: string; role: string } | null,
) {
  if (!active) return undefined;
  return organizations.find((organization) => organization.id === active.id && organization.role === active.role);
}
