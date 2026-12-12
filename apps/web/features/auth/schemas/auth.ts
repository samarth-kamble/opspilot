import { z } from "zod";

export const emailSchema = z.string().trim().min(1, "Enter your email address.").max(255, "Enter a shorter email address.")
  .refine((value) => /^[^\s@]+@[^\s@]+$/.test(value), "Enter a valid email address.")
  .transform((value) => value.toLowerCase());
const passwordRequired = z.string().refine((value) => !!value.trim(), "Enter your password.");
export const newPasswordSchema = passwordRequired
  .refine((value) => !/[\uD800-\uDFFF]/u.test(value), "Use a different character in your password.")
  .refine((value) => Array.from(value).length >= 15, "Use at least 15 characters.")
  .refine((value) => value.length <= 72 && new TextEncoder().encode(value).length <= 72,
    "Your password is too long. Shorten it or use fewer special characters.");
export const loginSchema = z.object({ email: emailSchema, password: passwordRequired.refine((v) => v.length <= 72, "Enter a shorter password.") });
export const registerSchema = z.object({ name: z.string().trim().min(1, "Enter your full name.").max(150, "Enter a shorter name."), email: emailSchema, password: newPasswordSchema });
export const emailRequestSchema = z.object({ email: emailSchema });
export const resetSchema = z.object({ newPassword: newPasswordSchema });
export const linkValueSchema = z.string().regex(/^[A-Za-z0-9_-]{43}$/);
export type LoginValues = z.infer<typeof loginSchema>;
export type RegisterValues = z.infer<typeof registerSchema>;
export type EmailValues = z.infer<typeof emailRequestSchema>;
export type ResetValues = z.infer<typeof resetSchema>;

export type FormKind = 'login' | 'register' | 'forgot-password' | 'reset-password';
export const credentialSchema = (kind: FormKind) => z.object({
  name: z.string(), email: z.string(), password: z.string(), newPassword: z.string(),
}).superRefine((values, context) => {
  const schema = { login: loginSchema, register: registerSchema, 'forgot-password': emailRequestSchema, 'reset-password': resetSchema }[kind];
  const result = schema.safeParse(values);
  if (!result.success) for (const issue of result.error.issues) context.addIssue({ code: "custom", path: issue.path, message: issue.message });
}).transform((values) => ({ ...values, name: values.name.trim(), email: values.email.trim().toLowerCase() }));
export type CredentialValues = { name: string; email: string; password: string; newPassword: string };
