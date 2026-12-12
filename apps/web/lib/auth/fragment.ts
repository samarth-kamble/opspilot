import { linkValueSchema } from "@/features/auth/schemas/auth";

export type FragmentState = { status: 'loading' | 'missing' | 'invalid' | 'cancelled' | 'consumed'; value?: never }
  | { status: 'ready'; value: string };
const loading: FragmentState = { status: 'loading' };

/** Runs on subscription, immediately removes the fragment and keeps it in memory only. */
export function createFragmentStore(field: 'token' | 'code', browser: () => Pick<Window, 'location' | 'history'> = () => window) {
  let state: FragmentState = loading;
  let initialized = false;
  const listeners = new Set<() => void>();
  return {
    snapshot: () => state,
    serverSnapshot: () => loading,
    subscribe: (listener: () => void) => {
      listeners.add(listener);
      if (!initialized) {
        initialized = true;
        try {
        const { location, history } = browser();
        const fragment = new URLSearchParams(location.hash.slice(1));
        // Preserve Next's history state, and never move secrets into the query string.
        if (location.hash) history.replaceState(history.state, '', location.pathname + location.search);
        const values = fragment.getAll(field);
        const failure = fragment.get('oauth_error');
        state = failure === 'cancelled' ? { status: 'cancelled' }
          : failure ? { status: 'invalid' }
          : values.length === 0 ? { status: 'missing' }
          : values.length === 1 && linkValueSchema.safeParse(values[0]).success ? { status: 'ready', value: values[0] }
          : { status: 'invalid' };
        } catch { state = { status: 'invalid' }; }
      }
      return () => { listeners.delete(listener); };
    },
    clear: () => { state = { status: 'consumed' }; for (const listener of listeners) listener(); },
  };
}
