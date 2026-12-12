import { z } from "zod";
import { api } from "@/lib/api/client";
import { ApiError } from "@/lib/api/errors";
import { publicApi } from "@/lib/api/http";
import { getSessionManager } from "@/lib/auth/session";
import {
  organizationSchema,
  organizationsSchema,
  type CreateOrganizationRequest,
} from "../types/contracts";

const path = "/api/v1/organizations";

export async function listOrganizations(signal?: AbortSignal) {
  const { data } = await api.get(path, { signal });
  const result = organizationsSchema.safeParse(data);
  if (!result.success) throw new ApiError("Couldn’t load your workspaces.", 502);
  return result.data;
}

export async function createOrganization(input: CreateOrganizationRequest) {
  const { data } = await api.post(path, input);
  const result = organizationSchema.safeParse(data);
  if (!result.success) throw new ApiError("Couldn’t confirm workspace creation. Check your workspace list.", 502);
  return result.data;
}

export async function activateOrganization(id: string) {
  const organizationId = z.uuid().parse(id);
  // Explicit bearer under the session lock. A normal interceptor could
  // recursively request that lock when refreshing after a rejection.
  return getSessionManager().activateOrganization(organizationId, async (token) => {
    const { data } = await publicApi.post(`${path}/${organizationId}/activate`, undefined, {
      headers: { Authorization: `Bearer ${token}` },
    });
    return data;
  });
}
