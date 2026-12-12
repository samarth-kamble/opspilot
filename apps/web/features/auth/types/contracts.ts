import { z } from "zod";

export const userSchema = z.object({
  id: z.uuid(), name: z.string(), email: z.string(), emailVerified: z.boolean(),
});
export const authResponseSchema = z.object({
  accessToken: z.string().min(1), tokenType: z.literal("Bearer"),
  expiresIn: z.number().positive(), user: userSchema,
});
export type User = z.infer<typeof userSchema>;
export type AuthResponse = z.infer<typeof authResponseSchema>;
export type OrganizationContext = { id: string; role: "OWNER" | "ADMIN" | "ENGINEER" | "VIEWER" };
export type Session = { response: AuthResponse; expiresAt: number };
export type RegisterRequest = { name: string; email: string; password: string };
export type LoginRequest = { email: string; password: string };
