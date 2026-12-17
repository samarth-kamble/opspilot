import { ApiError, SessionScopeError } from "@/lib/api/errors";
import type { HealthConfigurationInput, ServiceDetailsInput } from "./schemas/service";
import type { Service } from "./types/contracts";

export type RegistrationResult =
  | { kind: "complete" | "partial"; service: Service; error?: unknown }
  | { kind: "rejected"; error: unknown }
  | { kind: "uncertain" }
  | { kind: "busy" };

export function registrationFlow(
  register: (values: ServiceDetailsInput) => Promise<Service>,
  configure: (id: string, values: HealthConfigurationInput) => Promise<unknown>,
  assertScope: () => void,
) {
  let saved: Service | undefined;
  let uncertain = false;
  let complete = false;
  let running = false;
  return async (details: ServiceDetailsInput, check: HealthConfigurationInput): Promise<RegistrationResult> => {
    if (running || complete) return { kind: "busy" };
    if (uncertain) return { kind: "uncertain" };
    running = true;
    try {
      assertScope();
      if (!saved) {
        try {
          saved = await register(details);
        } catch (error) {
          assertScope();
          if (error instanceof SessionScopeError) throw error;
          if (!(error instanceof ApiError) || error.status === 0 || error.status >= 500) {
            uncertain = true;
            return { kind: "uncertain" };
          }
          return { kind: "rejected", error };
        }
      }
      assertScope();
      try {
        await configure(saved.id, check);
      } catch (error) {
        assertScope();
        if (error instanceof SessionScopeError) throw error;
        return { kind: "partial", service: saved, error };
      }
      assertScope();
      complete = true;
      return { kind: "complete", service: saved };
    } finally {
      running = false;
    }
  };
}
