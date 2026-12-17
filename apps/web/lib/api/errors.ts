import axios from "axios";

export class ApiError extends Error {
  constructor(message: string, public status = 0, public correlationId?: string, public retryAfter?: number,
    public fields: Record<string, string> = {}) {
    super(message); this.name = "ApiError";
  }
}

export class SessionScopeError extends ApiError {
  constructor() {
    super("Your account or workspace changed. Please try again.", 409);
  }
}

/** Keep response bodies, request configs and credentials out of application errors. */
export function toApiError(error: unknown): ApiError {
  if (error instanceof ApiError) return error;
  if (!axios.isAxiosError(error)) return new ApiError("We couldn't complete this request. Please try again.");
  const status = error.response?.status || 0;
  const url = error.config?.url || "";
  let message = "We couldn't complete this request. Please try again.";
  if (!status) message = "We couldn't connect. Check your connection and try again.";
  else if (status === 400) message = /verify-email|reset-password|oauth\/exchange/.test(url)
    ? "This link has expired or cannot be used. Please request a new one." : "Check your details and try again.";
  else if (status === 401) message = url.endsWith('/login') ? "Email or password is incorrect." : "Please log in to continue.";
  else if (status === 409) message = url.endsWith('/register') ? "An account with this email already exists. Please log in." : "This action conflicts with a recent change. Please try again.";
  else if (status === 429) message = "Too many attempts. Please wait before trying again.";
  else if (status >= 500) message = "OpsPilot is temporarily unavailable. Please try again later.";
  const headers = error.response?.headers;
  const retry = Number(headers?.['retry-after']);
  const fields: Record<string, string> = {};
  const problem = error.response?.data;
  if (status === 409 && /^\/api\/v1\/services(?:\/[^/]+)?$/.test(url) &&
      problem?.detail === "A service with that slug already exists.") {
    fields.slug = "This service slug is already in use.";
  }
  // RFC ProblemDetail extensions are untrusted; never echo rejected values or technical details.
  const errors = problem && typeof problem === 'object' ? problem.errors : undefined;
  const names = Array.isArray(errors)
    ? errors.filter((item) => item && typeof item.field === 'string').map((item) => item.field)
    : errors && typeof errors === 'object' ? Object.keys(errors) : [];
  for (const key of ['name', 'email', 'password', 'newPassword']) {
    if (names.includes(key)) fields[key] = key === 'email' ? "Enter a valid email address." : key === 'name' ? "Check your name." : "Choose a different password.";
  }
  const correlation = headers?.['x-correlation-id'];
  return new ApiError(message, status, typeof correlation === 'string' ? correlation.slice(0,64) : undefined,
    Number.isFinite(retry) && retry > 0 ? retry : undefined, fields);
}
