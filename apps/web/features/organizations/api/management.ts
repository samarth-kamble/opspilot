import { z } from "zod";
import { api } from "@/lib/api/client";
import {
  invitationPageSchema, invitationRoleSchema, invitationSchema, memberSchema, organizationSchema,
} from "../types/contracts";

const workspace = (id: string) => `/api/v1/organizations/${z.uuid().parse(id)}`;
const member = (id: string, memberId: string) => `${workspace(id)}/members/${z.uuid().parse(memberId)}`;
const invitation = (id: string, invitationId: string) => `${workspace(id)}/invitations/${z.uuid().parse(invitationId)}`;

export async function getWorkspace(id: string, signal?: AbortSignal) {
  return organizationSchema.parse((await api.get(workspace(id), { signal })).data);
}
export async function updateWorkspace(id: string, values: { name: string; slug: string; logo?: string }) {
  return organizationSchema.parse((await api.patch(workspace(id), values)).data);
}
export async function deactivateWorkspace(id: string) {
  await api.delete(workspace(id));
}
export async function listMembers(id: string, signal?: AbortSignal) {
  return z.array(memberSchema).parse((await api.get(`${workspace(id)}/members`, { signal })).data);
}
export async function updateMemberRole(id: string, memberId: string, role: z.infer<typeof invitationRoleSchema>) {
  return memberSchema.parse((await api.patch(member(id, memberId), { role: invitationRoleSchema.parse(role) })).data);
}
export async function removeMember(id: string, memberId: string) {
  await api.delete(member(id, memberId));
}
export async function transferOwnership(id: string, memberId: string) {
  await api.post(`${workspace(id)}/transfer-ownership`, { memberId: z.uuid().parse(memberId) });
}
export async function listInvitations(id: string, page: number, signal?: AbortSignal) {
  const params = { page: z.number().int().min(0).max(1_000_000).parse(page), size: 20 };
  return invitationPageSchema.parse((await api.get(`${workspace(id)}/invitations`, { params, signal })).data);
}
export async function sendInvitation(id: string, input: { email: string; role: z.infer<typeof invitationRoleSchema> }) {
  return invitationSchema.parse((await api.post(`${workspace(id)}/invitations`, input)).data);
}
export async function resendInvitation(id: string, invitationId: string) {
  return invitationSchema.parse((await api.post(`${invitation(id, invitationId)}/resend`)).data);
}
export async function revokeInvitation(id: string, invitationId: string) {
  await api.delete(invitation(id, invitationId));
}
