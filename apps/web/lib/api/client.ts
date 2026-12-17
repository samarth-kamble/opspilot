import { type AxiosRequestConfig, type InternalAxiosRequestConfig } from "axios";
import { createGatewayClient } from "./http";
import { ApiError, SessionScopeError, toApiError } from "./errors";
import { authScope, useAuthStore } from "@/stores/auth-store";
import { getSessionManager } from "@/lib/auth/session";

export type ScopedRequestConfig = AxiosRequestConfig & { expectedScope: string };

type RetryConfig = InternalAxiosRequestConfig & {
  expectedScope?: string;
  authRetried?: boolean;
  authScopeKey?: string;
  authContextVersion?: number;
};

let contextVersion = 0;
let scopedVersion = 0;
useAuthStore.subscribe((state, previous) => {
  const contextChanged = authScope(state) !== authScope(previous);
  if (contextChanged) contextVersion++;
  if (contextChanged || (state.status === "authenticated") !== (previous.status === "authenticated")) scopedVersion++;
});

function isStale(request: RetryConfig) {
  return (request.authContextVersion !== undefined && request.authContextVersion !== contextVersion) ||
    (request.expectedScope !== undefined && request.expectedScope !== captureApiScope());
}

export function captureApiScope() {
  return `${scopedVersion}/${authScope(useAuthStore.getState())}`;
}

export function assertApiScope(expectedScope: string) {
  if (useAuthStore.getState().status !== "authenticated" || captureApiScope() !== expectedScope) {
    throw new SessionScopeError();
  }
}

export const api = createGatewayClient();
api.interceptors.request.use(async (config) => {
  const request = config as RetryConfig;
  const before = useAuthStore.getState();
  const originalScope = authScope(before);
  const originalVersion = contextVersion;
  if (request.expectedScope !== undefined) assertApiScope(request.expectedScope);
  if (isStale(request)) throw new SessionScopeError();
  const token = await getSessionManager().token();
  const currentScope = authScope(useAuthStore.getState());
  if (
    (before.user && (originalScope !== currentScope || originalVersion !== contextVersion)) ||
    isStale(request) ||
    (request.authScopeKey && request.authScopeKey !== currentScope)
  ) {
    throw new SessionScopeError();
  }
  request.authScopeKey = currentScope;
  request.authContextVersion = contextVersion;
  request.headers.set("Authorization", `Bearer ${token}`);
  return request;
});

api.interceptors.response.use(
  (response) => {
    if (isStale(response.config as RetryConfig)) throw new SessionScopeError();
    return response;
  },
  async (error) => {
    const config = error?.config as RetryConfig | undefined;
    if (config && isStale(config)) throw new SessionScopeError();
    const problem = toApiError(error);
    if (problem.status !== 401 || !config) throw problem;
    const current = useAuthStore.getState();
    if (config.authScopeKey && config.authScopeKey !== authScope(current)) throw new SessionScopeError();
    if (config.authRetried) {
      if (config.headers.get("Authorization") === `Bearer ${current.accessToken}`) {
        getSessionManager().invalidate();
      }
      throw problem;
    }
    config.authRetried = true;
    const oldToken = String(config.headers.get("Authorization") || "").replace(
      /^Bearer /,
      "",
    );
    await getSessionManager().refresh(oldToken);
    if (!["get", "head"].includes(config.method?.toLowerCase() || "get")) {
      throw new ApiError(
        "Your session changed. Please try the action again.",
        401,
      );
    }
    return api.request(config);
  },
);
