import { z } from "zod";
import { api } from "@/lib/api/client";
import { publicApi } from "@/lib/api/http";
import { getSessionManager } from "@/lib/auth/session";

const sessionSchema = z.object({
  id: z.uuid(),
  userAgent: z.string().nullable(),
  ipAddress: z.string().nullable(),
  createdAt: z.iso.datetime({ offset: true }),
  expiresAt: z.iso.datetime({ offset: true }),
});
export type Session = z.infer<typeof sessionSchema>;

export async function listSessions(signal?: AbortSignal) {
  return z.array(sessionSchema).parse((await api.get("/api/v1/auth/sessions", { signal })).data);
}

export async function revokeSession(id: string, current: boolean) {
  const path = `/api/v1/auth/sessions/${z.uuid().parse(id)}`;
  if (!current) {
    await api.delete(path);
    return;
  }
  await getSessionManager().revokeCurrentSession(async (token) => {
    await publicApi.delete(path, { headers: { Authorization: `Bearer ${token}` } });
  });
}

export async function revokeAllSessions() {
  await getSessionManager().revokeCurrentSession(async (token) => {
    await publicApi.post("/api/v1/auth/logout-all", undefined, { headers: { Authorization: `Bearer ${token}` } });
  });
}
