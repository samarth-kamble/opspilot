import { z } from "zod";
import { api } from "@/lib/api/client";
import { ApiError } from "@/lib/api/errors";
import { cookieHeaders, publicApi } from "@/lib/api/http";
import { getSessionManager } from "@/lib/auth/session";
import { linkValueSchema } from "@/features/auth/schemas/auth";

const path = "/api/v1/auth/oauth";
const providerSchema = z.enum(["google", "github"]);
export type Provider = z.infer<typeof providerSchema>;
const accountSchema = z.object({
  id: z.uuid(), provider: z.enum(["credential", "google", "github"]),
  usable: z.boolean(), createdAt: z.iso.datetime({ offset: true }),
});
export type AccountMethod = z.infer<typeof accountSchema>;
const proofSchema = z.object({
  reauthenticationToken: linkValueSchema, expiresIn: z.number().int().positive().max(3600),
});
export type ReauthenticationProof = z.infer<typeof proofSchema>;
const linkSchema = z.object({ status: z.literal("linked"), accountId: z.uuid(), provider: providerSchema });
const providerDestinations = {
  google: "https://accounts.google.com/o/oauth2/v2/auth",
  github: "https://github.com/login/oauth/authorize",
};

export function trustedAuthorizationUrl(provider: Provider, target: string) {
  if (!URL.canParse(target)) throw new ApiError("Couldn’t open the sign-in provider.", 502);
  const url = new URL(target);
  const expected = new URL(providerDestinations[provider]);
  if (url.origin !== expected.origin || url.pathname !== expected.pathname || url.username || url.password || url.hash) {
    throw new ApiError("Couldn’t open the sign-in provider.", 502);
  }
  return url.toString();
}

export async function listConnections(signal?: AbortSignal) {
  return z.array(accountSchema).parse((await api.get(path + "/accounts", { signal })).data);
}

export async function reauthenticatePassword(password: string) {
  const { data } = await api.post(path + "/reauthenticate", { password }, { headers: cookieHeaders });
  return proofSchema.parse(data);
}

export async function startProviderReauthentication(provider: Provider) {
  const { data } = await api.post(`${path}/${provider}/reauthenticate`, undefined, { headers: cookieHeaders });
  return trustedAuthorizationUrl(provider, z.object({ authorizationUrl: z.string() }).parse(data).authorizationUrl);
}

export async function startProviderLink(provider: Provider, reauthenticationToken: string) {
  const { data } = await api.post(`${path}/${provider}/link`, { reauthenticationToken }, { headers: cookieHeaders });
  return trustedAuthorizationUrl(provider, z.object({ authorizationUrl: z.string() }).parse(data).authorizationUrl);
}

export async function exchangeConnection(code: string, mode: "reauth" | "link") {
  const { data } = await publicApi.post(path + "/exchange", { code }, { headers: cookieHeaders });
  return mode === "reauth"
    ? { mode, proof: proofSchema.parse(data) } as const
    : { mode, connection: linkSchema.parse(data) } as const;
}

export async function unlinkConnection(id: string, reauthenticationToken: string) {
  const url = `${path}/accounts/${z.uuid().parse(id)}`;
  await getSessionManager().revokeCurrentSession(async (token) => {
    await publicApi.delete(url, { data: { reauthenticationToken }, headers: { ...cookieHeaders, Authorization: `Bearer ${token}` } });
  });
}
