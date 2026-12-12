"use client";

import { useMutation } from "@tanstack/react-query";
import { toApiError } from "@/lib/api/errors";
import { getSessionManager } from "@/lib/auth/session";
import * as auth from "../api/auth-api";

/** Do not retain credentials in completed mutation-cache variables. */
function erase(input: unknown) {
  if (!input || typeof input !== "object") return;
  for (const key of ["password", "newPassword", "token", "code"])
    if (key in input) (input as Record<string, unknown>)[key] = "";
}

export function useAuthMutation<T, R>(run: (input: T) => Promise<R>) {
  return useMutation<R, Error, T>({
    mutationFn: async (input) => {
      try {
        return await run(input);
      } catch (error) {
        throw toApiError(error);
      }
    },
    retry: false,
    gcTime: 0,
    onSettled: (_data, _error, input) => erase(input),
  });
}
export const useLogin = () => useAuthMutation(auth.login);
export const useRegistration = () => useAuthMutation(auth.register);
export const useForgotPassword = () => useAuthMutation(auth.forgotPassword);
export const usePasswordReset = () => useAuthMutation(auth.resetPassword);
export const useResendVerification = () =>
  useAuthMutation(auth.resendVerification);
export const useEmailVerification = () =>
  useAuthMutation((input: { token: string }) => auth.verifyEmail(input.token));
export const useOAuthExchange = () =>
  useAuthMutation((input: { code: string }) => auth.exchangeOAuth(input.code));
export const useLogout = () =>
  useAuthMutation<void, void>(async () => getSessionManager().logout());
