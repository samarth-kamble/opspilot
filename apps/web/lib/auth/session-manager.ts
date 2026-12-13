import {
  authResponseSchema,
  type AuthResponse,
  type Session,
} from "@/features/auth/types/contracts";
import {
  type AuthStore,
  initialAuthState,
  sessionState,
  tokenClaims,
} from "@/stores/auth-store";
import { ApiError, toApiError } from "@/lib/api/errors";

export const SAFETY_KEY = "opspilot.auth.safety.v1";
export const LOCK_NAME = "opspilot.auth.lifecycle.v1";
type Safety = {
  id: string;
  status: "ready" | "refreshing" | "activating" | "changing" | "signed-out" | "uncertain";
};
type Channel = {
  postMessage(data: unknown): void;
  addEventListener(
    type: "message",
    listener: (event: MessageEvent) => void,
  ): void;
  close(): void;
};
export type SessionPlatform = {
  storage: Pick<Storage, "getItem" | "setItem"> | null;
  channel: Channel | null;
  lock: (<T>(run: () => Promise<T>) => Promise<T>) | null;
  listenStorage?: (listener: () => void) => () => void;
  peerWaitMs?: number;
};
type Transport = {
  refresh: () => Promise<unknown>;
  logout: () => Promise<void>;
};
const storageUnavailable = () =>
  new ApiError(
    "Your browser couldn’t save a secure session. Check its privacy settings or try another browser.",
    503,
  );
const unavailable = () =>
  new ApiError("We couldn't restore your session. Please log in again.", 503);

/** Serializes refresh-cookie mutations; storage contains safety markers only, never credentials. */
export class SessionManager {
  private flight: Promise<Session> | null = null;
  private epoch = 0;
  private revision: string | null = null;
  private id = crypto.randomUUID();
  private waiters = new Set<() => void>();
  private stopStorage?: () => void;
  private localQueue: Promise<unknown> = Promise.resolve();

  constructor(
    private store: AuthStore,
    private transport: Transport,
    private platform: SessionPlatform,
  ) {
    platform.channel?.addEventListener("message", (event) =>
      this.receive(event.data),
    );
    this.stopStorage = platform.listenStorage?.(() => this.noticeState());
  }
  dispose() {
    this.platform.channel?.close();
    this.stopStorage?.();
  }
  private safety(): Safety {
    if (!this.platform.storage) throw storageUnavailable();
    try {
      const raw = this.platform.storage.getItem(SAFETY_KEY);
      // Sign-in writes a marker before issuing a session. A fresh browser has
      // no session to restore, so opening the login page shouldn't call refresh.
      if (!raw) return { id: "initial", status: "signed-out" };
      const value = JSON.parse(raw);
      if (
        typeof value.id !== "string" ||
        ![
          "ready",
          "refreshing",
          "activating",
          "changing",
          "signed-out",
          "uncertain",
        ].includes(value.status)
      )
        throw new Error();
      return value;
    } catch {
      throw storageUnavailable();
    }
  }
  private mark(status: Safety["status"]): Safety {
    const value = { id: crypto.randomUUID(), status };
    if (!this.platform.storage) throw storageUnavailable();
    try {
      this.platform.storage.setItem(SAFETY_KEY, JSON.stringify(value));
    } catch {
      throw storageUnavailable();
    }
    return value;
  }
  private send(message: Record<string, unknown>) {
    this.platform.channel?.postMessage({ ...message, sender: this.id });
  }
  private clear(status: "anonymous" | "checking" = "anonymous") {
    this.epoch++;
    this.revision = null;
    this.store.setState({ ...initialAuthState, status });
  }
  private unavailable(error: unknown) {
    this.store.setState({
      status: "unavailable",
      error: toApiError(error).message,
    });
  }
  private noticeState() {
    try {
      const safety = this.safety();
      if (safety.status === "signed-out") this.clear();
      else if (safety.status === "uncertain") {
        this.epoch++;
        this.unavailable(unavailable());
      } else if (safety.status === "changing") this.clear("checking");
      else if (safety.status === "ready" && this.revision !== safety.id)
        void this.refresh().catch(() => {});
    } catch (error) {
      this.unavailable(error);
    }
  }
  private snapshot(excluded?: string): Session | null {
    const state = this.store.getState();
    if (
      state.status !== "authenticated" ||
      !state.accessToken ||
      !state.user ||
      state.accessToken === excluded ||
      state.expiresAt <= Date.now() + 30000
    )
      return null;
    const safety = this.safety();
    if (safety.status !== "ready" || safety.id !== this.revision) return null;
    return {
      expiresAt: state.expiresAt,
      response: {
        accessToken: state.accessToken,
        tokenType: "Bearer",
        expiresIn: Math.max(
          1,
          Math.floor((state.expiresAt - Date.now()) / 1000),
        ),
        user: state.user,
      },
    };
  }
  private parse(raw: unknown, absoluteExpiry?: number): Session {
    const parsed = authResponseSchema.safeParse(raw);
    if (!parsed.success) throw unavailable();
    const claims = tokenClaims(parsed.data.accessToken);
    if (
      claims.sub !== parsed.data.user.id ||
      typeof claims.exp !== "number" ||
      claims.exp * 1000 <= Date.now()
    )
      throw unavailable();
    return {
      response: parsed.data,
      expiresAt: Math.min(
        Date.now() + parsed.data.expiresIn * 1000,
        claims.exp * 1000,
        absoluteExpiry ?? Infinity,
      ),
    };
  }
  private receive(raw: unknown) {
    if (!raw || typeof raw !== "object") return;
    const message = raw as Record<string, unknown>;
    if (message.sender === this.id) return;
    try {
      if (message.type === "request") {
        const session = this.snapshot(
          typeof message.excluded === "string" ? message.excluded : undefined,
        );
        if (session)
          this.send({
            type: "session",
            target: message.sender,
            revision: this.revision,
            session,
          });
      } else if (
        message.type === "session" &&
        (!message.target || message.target === this.id)
      ) {
        const safety = this.safety();
        if (
          safety.status !== "ready" ||
          safety.id !== message.revision ||
          !message.session ||
          typeof message.session !== "object"
        )
          return;
        const payload = message.session as Session;
        if (typeof payload.expiresAt !== "number") return;
        const session = this.parse(payload.response, payload.expiresAt);
        this.revision = safety.id;
        this.store.setState(sessionState(session));
        for (const done of this.waiters) done();
      } else if (message.type === "state") this.noticeState();
    } catch {
      /* Ignore malformed same-origin messages; they cannot authorize server requests. */
    }
  }
  private async peers(excluded?: string) {
    if (!this.platform.channel) return;
    await new Promise<void>((resolve) => {
      const finish = () => {
        clearTimeout(timer);
        this.waiters.delete(finish);
        resolve();
      };
      const timer = setTimeout(finish, this.platform.peerWaitMs ?? 180);
      this.waiters.add(finish);
      this.send({ type: "request", excluded });
    });
  }
  private locked<T>(run: () => Promise<T>): Promise<T> {
    if (this.platform.lock) return this.platform.lock(run);
    const task = this.localQueue.then(run, run);
    this.localQueue = task.catch(() => {});
    return task;
  }
  private commit(raw: unknown): Session {
    return this.publish(this.parse(raw));
  }
  private publish(session: Session): Session {
    const ready = this.mark("ready");
    this.revision = ready.id;
    this.store.setState(sessionState(session));
    this.send({ type: "session", revision: ready.id, session });
    return session;
  }
  private notify(status: Safety["status"]) {
    this.mark(status);
    this.send({ type: "state" });
  }
  async restore(): Promise<void> {
    if (this.store.getState().status !== "checking") return;
    try {
      await this.refresh();
    } catch (error) {
      if (toApiError(error).status !== 401) throw error;
    }
  }
  refresh(excluded?: string): Promise<Session> {
    if (this.flight) return this.flight;
    this.flight = this.locked(async () => {
      try {
        let safety = this.safety();
        if (safety.status === "signed-out") {
          this.clear();
          throw new ApiError("Please log in to continue.", 401);
        }
        if (safety.status !== "ready" && safety.status !== "activating") throw unavailable();
        await this.peers(excluded);
        safety = this.safety();
        if (safety.status === "signed-out") {
          this.clear();
          throw new ApiError("Please log in to continue.", 401);
        }
        const current = this.snapshot(excluded);
        if (current) return current;
        if (
          (safety.status !== "ready" && safety.status !== "activating") ||
          !this.platform.lock ||
          !this.platform.channel
        )
          throw unavailable();
        // Persist a non-secret crash/uncertain-response guard BEFORE rotating the cookie.
        const rotating = this.mark("refreshing");
        const epoch = this.epoch;
        try {
          const raw = await this.transport.refresh();
          if (epoch !== this.epoch || this.safety().id !== rotating.id)
            throw new ApiError("Please log in to continue.", 401);
          return this.commit(raw);
        } catch (error) {
          if (this.safety().id !== rotating.id)
            throw new ApiError("Please log in to continue.", 401);
          if (toApiError(error).status === 401) {
            this.notify("signed-out");
            this.clear();
          } else this.notify("uncertain");
          throw error;
        }
      } catch (error) {
        if (toApiError(error).status !== 401) this.unavailable(error);
        throw error;
      }
    })
      .catch((error) => {
        if (toApiError(error).status !== 401) this.unavailable(error);
        throw toApiError(error);
      })
      .finally(() => {
        this.flight = null;
      });
    return this.flight;
  }
  async token(): Promise<string> {
    const current = this.snapshot();
    if (current) return current.response.accessToken;
    const refreshed = await this.refresh();
    if (refreshed.expiresAt <= Date.now())
      throw new ApiError("Please log in to continue.", 401);
    return refreshed.response.accessToken;
  }
  async activateOrganization(id: string, run: (token: string) => Promise<unknown>) {
    if (!this.platform.lock || !this.platform.channel) {
      throw new ApiError("Workspace switching is unavailable in this browser.", 503);
    }
    const original = tokenClaims(await this.token());
    let reconcile = false;
    try {
      return await this.locked(async () => {
        if (!this.snapshot()) await this.peers();
        const current = this.snapshot();
        if (!current || typeof original.sid !== "string") {
          throw new ApiError("Your session changed. Please try again.", 409);
        }
        const claims = tokenClaims(current.response.accessToken);
        if (claims.sub !== original.sub || claims.sid !== original.sid) {
          throw new ApiError("Your session changed. Please try again.", 409);
        }
        const operation = this.mark("activating");
        try {
          const session = this.parse(await run(current.response.accessToken));
          const next = tokenClaims(session.response.accessToken);
          if (next.sub !== claims.sub || next.sid !== claims.sid || sessionState(session).organization?.id !== id) {
            throw new ApiError("Couldn’t confirm the workspace change. Try again.", 502);
          }
          if (this.safety().id !== operation.id) {
            throw new ApiError("Your session changed. Please try again.", 409);
          }
          return this.publish(session);
        } catch (error) {
          if (this.safety().id === operation.id) {
            const { status } = toApiError(error);
            if (status === 0 || status === 401 || status >= 500) {
              // Activation can change tenant claims but never consumes the refresh cookie.
              // Reconcile with a coordinated refresh instead of replaying the mutation.
              this.revision = null;
              this.notify("ready");
              reconcile = true;
            } else this.publish(current);
          }
          throw error;
        }
      });
    } catch (error) {
      if (reconcile) await this.refresh().catch(() => {});
      throw toApiError(error);
    }
  }
  async revokeCurrentSession(run: (token: string) => Promise<void>) {
    const original = tokenClaims(await this.token());
    return this.locked(async () => {
      if (!this.snapshot()) await this.peers();
      const current = this.snapshot();
      const claims = current && tokenClaims(current.response.accessToken);
      if (!current || !claims || typeof original.sid !== "string" ||
          claims.sub !== original.sub || claims.sid !== original.sid) {
        throw new ApiError("Your session changed. Please try again.", 409);
      }
      const revision = this.safety().id;
      await run(current.response.accessToken);
      if (this.safety().id === revision) this.invalidate();
    });
  }
  authenticate(run: () => Promise<AuthResponse>): Promise<Session> {
    return this.locked(async () => {
      this.clear("checking");
      let changing: Safety | undefined;
      try {
        changing = this.mark("changing");
        this.send({ type: "state" });
        const epoch = this.epoch;
        const response = await run();
        if (this.epoch !== epoch || this.safety().id !== changing.id)
          throw new ApiError("Sign-in was interrupted. Please try again.", 401);
        return this.commit(response);
      } catch (error) {
        if (changing && this.safety().id === changing.id) {
          const definitive =
            toApiError(error).status >= 400 && toApiError(error).status < 500;
          this.notify(definitive ? "signed-out" : "uncertain");
          if (definitive) this.clear();
          else this.unavailable(error);
        } else if (!changing) this.unavailable(error);
        throw error;
      }
    });
  }
  invalidate() {
    this.clear();
    try {
      this.notify("signed-out");
    } catch {
      this.send({ type: "state" });
    }
  }
  async logout() {
    this.invalidate();
    return this.locked(async () => {
      this.invalidate();
      await this.transport.logout();
    });
  }
}
