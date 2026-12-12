import { type InternalAxiosRequestConfig } from "axios";
import { createGatewayClient } from "./http";
import { ApiError, toApiError } from "./errors";
import { authScope, useAuthStore } from "@/stores/auth-store";
import { getSessionManager } from "@/lib/auth/session";

type RetryConfig = InternalAxiosRequestConfig & {
  authRetried?: boolean;
  authScopeKey?: string;
};


export const api = createGatewayClient();
api.interceptors.request.use(async (config) => {
  const request = config as RetryConfig;
  const before = useAuthStore.getState();
  const originalScope = authScope(before);
  const token = await getSessionManager().token();
  const currentScope = authScope(useAuthStore.getState());
  if (
    (before.user && originalScope !== currentScope) ||
    (request.authScopeKey && request.authScopeKey !== currentScope)
  ) {
    throw new ApiError(
      "Your account or organization changed. Please try the action again.",
      409,
    );
  }
  request.authScopeKey = currentScope;
  request.headers.set("Authorization", `Bearer ${token}`);
  return request;
});

api.interceptors.response.use(
  (response) => response,
  async (error) => {
    const problem = toApiError(error);
    const config = error?.config as RetryConfig | undefined;
    if (problem.status !== 401 || !config) throw problem;
    if (config.authRetried) {
      getSessionManager().invalidate();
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
