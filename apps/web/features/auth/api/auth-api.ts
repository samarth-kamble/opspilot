import { publicApi, cookieHeaders } from "@/lib/api/http";
import { ApiError } from "@/lib/api/errors";
import { getSessionManager } from "@/lib/auth/session";
import {
  authResponseSchema,
  userSchema,
  type RegisterRequest,
  type LoginRequest,
} from "../types/contracts";

export const register = async (input: RegisterRequest) =>
  userSchema.parse((await publicApi.post("/api/v1/auth/register", input)).data);
export const login = (input: LoginRequest) =>
  getSessionManager().authenticate(async () =>
    authResponseSchema.parse(
      (await publicApi.post("/api/v1/auth/login", input)).data,
    ),
  );
export const verifyEmail = async (token: string) => {
  await publicApi.post("/api/v1/auth/verify-email", { token });
};
export const resendVerification = async (input: { email: string }) => {
  await publicApi.post("/api/v1/auth/resend-verification", input);
};

export const forgotPassword = async (input: { email: string }) => {
  await publicApi.post("/api/v1/auth/forgot-password", input);
};

export const resetPassword = async (input: {
  token: string;
  newPassword: string;
}) => {
  await publicApi.post("/api/v1/auth/reset-password", input);
  getSessionManager().invalidate();
};

// Strict Mode/remounts join the pending request. A consumed code is never sent twice.
const exchanges = new Map<string, Promise<unknown>>();
const consumed = new Set<string>();
export async function exchangeOAuth(code: string) {
  const pending = exchanges.get(code);
  if (pending) return pending;
  if (consumed.has(code))
    throw new ApiError(
      "This sign-in link has already been used. Please log in again.",
      400,
    );
  consumed.add(code);
  if (consumed.size > 32) consumed.delete(consumed.values().next().value!);
  const task = getSessionManager()
    .authenticate(async () =>
      authResponseSchema.parse(
        (
          await publicApi.post(
            "/api/v1/auth/oauth/exchange",
            { code },
            { headers: cookieHeaders },
          )
        ).data,
      ),
    )
    .finally(() => exchanges.delete(code));
  exchanges.set(code, task);
  return task;
}
