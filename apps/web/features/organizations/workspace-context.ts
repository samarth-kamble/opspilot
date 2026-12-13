"use client";

import { createContext, useContext } from "react";
import type { Organization } from "./types/contracts";

export const WorkspaceContext = createContext<Organization | null>(null);

export function useWorkspace() {
  const organization = useContext(WorkspaceContext);
  if (!organization) throw new Error("Workspace context is unavailable.");
  return organization;
}
