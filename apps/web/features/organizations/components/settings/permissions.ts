import type { Organization } from "../../types/contracts";

type Role = Organization["role"];
export type EditableRole = Exclude<Role, "OWNER">;

export function managedRoles(role: Role): EditableRole[] {
  if (role === "OWNER") return ["ADMIN", "ENGINEER", "VIEWER"];
  return role === "ADMIN" ? ["ENGINEER", "VIEWER"] : [];
}

export function canManageMember(actor: Role, target: Role, ownerCount: number) {
  return target === "OWNER" ? actor === "OWNER" && ownerCount > 1 : managedRoles(actor).some((role) => role === target);
}

export const roleLabels: Record<Role, string> = {
  OWNER: "Owner", ADMIN: "Admin", ENGINEER: "Engineer", VIEWER: "Viewer",
};
