"use client";

import { create } from "zustand";
import type { StoreApi } from "zustand";
import type { OrganizationContext, Session, User } from "@/features/auth/types/contracts";

export type AuthStatus = "checking" | "anonymous" | "authenticated" | "unavailable";
export type AuthState = {
  accessToken: string | null;
  expiresAt: number;
  user: User | null;
  organization: OrganizationContext | null;
  status: AuthStatus;
  error: string | null;
};
export const initialAuthState: AuthState = { accessToken: null, expiresAt: 0, user: null, organization: null, status: 'checking', error: null };
export const useAuthStore = create<AuthState>(() => ({ ...initialAuthState }));
export type AuthStore = StoreApi<AuthState>;

export function tokenClaims(token: string): Record<string, unknown> {
  try {
    const part = token.split('.')[1].replace(/-/g,'+').replace(/_/g,'/');
    return JSON.parse(atob(part)) as Record<string, unknown>;
  } catch { return {}; }
}

export function sessionState(session: Session): Partial<AuthState> {
  const claims = tokenClaims(session.response.accessToken);
  const roles = ['OWNER','ADMIN','ENGINEER','VIEWER'];
  // Display/cache context only. All authorization remains on the server.
  const organization = typeof claims.org_id === 'string' && typeof claims.role === 'string' && roles.includes(claims.role)
    ? { id: claims.org_id, role: claims.role as OrganizationContext['role'] } : null;
  return { accessToken: session.response.accessToken, expiresAt: session.expiresAt, user: session.response.user,
    organization, status: 'authenticated', error: null };
}

export function authScope(state: AuthState) {
  return `${state.user?.id || ''}:${state.organization?.id || ''}:${state.organization?.role || ''}`;
}
