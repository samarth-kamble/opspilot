"use client";

import { useState, type FormEvent } from "react";

import { PasswordInput } from "@/components/shared/password-input";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { emailError, passwordError } from "../schemas/validation";
import { AuthLink } from "./auth-navigation";
import { AuthMessage } from "./auth-message";

type FormKind = "login" | "register" | "forgot-password" | "reset-password";
type Errors = Partial<Record<"name" | "email" | "password", string>>;

const actions: Record<FormKind, string> = {
  login: "Log in",
  register: "Create account",
  "forgot-password": "Send reset link",
  "reset-password": "Reset password",
};

export function CredentialForm({ kind }: { kind: FormKind }) {
  const [errors, setErrors] = useState<Errors>({});
  const [submitted, setSubmitted] = useState(false);
  const newPassword = kind === "register" || kind === "reset-password";
  const passwordName = kind === "reset-password" ? "newPassword" : "password";
  const hasEmail = kind !== "reset-password";
  const hasPassword = kind !== "forgot-password";

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const data = new FormData(form);
    const next: Errors = {};
    if (kind === "register") {
      const name = String(data.get("name") ?? "").trim();
      if (!name || name.length > 150)
        next.name = "Enter your full name, up to 150 characters.";
    }
    if (hasEmail) {
      const issue = emailError(String(data.get("email") ?? ""));
      if (issue) next.email = issue;
    }
    if (hasPassword) {
      const value = String(data.get(passwordName) ?? "");
      const issue = newPassword
        ? passwordError(value)
        : !value.trim()
          ? "Enter your password."
          : undefined;
      if (issue) next.password = issue;
    }
    setErrors(next);
    setSubmitted(false);
    const first = Object.keys(next)[0];
    if (first) {
      const field = form.elements.namedItem(
        first === "password" ? passwordName : first,
      );
      if (field instanceof HTMLElement) field.focus();
      return;
    }
    setSubmitted(true);
  }

  return (
    <form
      noValidate
      onSubmit={submit}
      className="space-y-4"
      aria-label={actions[kind]}
    >
      {kind === "register" && (
        <div className="space-y-2">
          <Label htmlFor="auth-name" className="sr-only">
            Full name
          </Label>
          <Input
            id="auth-name"
            name="name"
            autoComplete="name"
            maxLength={150}
            required
            className="h-11"
            placeholder="Your full name"
            aria-invalid={!!errors.name}
            aria-describedby={errors.name ? "name-error" : undefined}
          />
          {errors.name && (
            <p role="alert" id="name-error" className="text-xs text-critical">
              {errors.name}
            </p>
          )}
        </div>
      )}
      {hasEmail && (
        <div className="space-y-2">
          <Label
            htmlFor="auth-email"
            className={kind === "forgot-password" ? undefined : "sr-only"}
          >
            Email address
          </Label>
          <Input
            id="auth-email"
            name="email"
            type="email"
            autoComplete="email"
            maxLength={255}
            required
            className="h-11"
            placeholder="you@example.com"
            aria-invalid={!!errors.email}
            aria-describedby={errors.email ? "email-error" : undefined}
          />
          {errors.email && (
            <p role="alert" id="email-error" className="text-xs text-critical">
              {errors.email}
            </p>
          )}
        </div>
      )}
      {hasPassword && (
        <div className="space-y-2">
          <Label htmlFor="auth-password" className="sr-only">
            {kind === "reset-password" ? "New password" : "Password"}
          </Label>
          <PasswordInput
            id="auth-password"
            name={passwordName}
            autoComplete={newPassword ? "new-password" : "current-password"}
            maxLength={72}
            required
            className="h-11"
            placeholder={
              newPassword ? "Create a strong password" : "Enter your password"
            }
            aria-invalid={!!errors.password}
            aria-describedby={
              errors.password
                ? "password-error"
                : newPassword
                  ? "password-help"
                  : undefined
            }
          />
          {kind === "login" && (
            <div className="text-right">
              <AuthLink
                href="/forgot-password"
                className="text-xs text-muted-foreground underline-offset-4 hover:text-foreground hover:underline"
              >
                Forgot password?
              </AuthLink>
            </div>
          )}
          {newPassword && (
            <p
              id="password-help"
              className="text-xs leading-5 text-muted-foreground"
            >
              15+ characters · 72 UTF-8 bytes maximum.
            </p>
          )}
          {errors.password && (
            <p
              role="alert"
              id="password-error"
              className="text-xs text-critical"
            >
              {errors.password}
            </p>
          )}
        </div>
      )}
      {submitted && (
        <AuthMessage>
          The form is valid for this preview. {actions[kind]} is not connected
          yet. No information was sent.
        </AuthMessage>
      )}
      <Button type="submit" className="h-11 w-full">
        {actions[kind]}
      </Button>
    </form>
  );
}
