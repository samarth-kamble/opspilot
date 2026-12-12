import type { QueryClient } from "@tanstack/react-query";
import { authScope, type AuthStore } from "@/stores/auth-store";

export function bindAuthCache(store: AuthStore, client: QueryClient) {
  return store.subscribe((state, previous) => {
    if (authScope(state) !== authScope(previous) || (state.status === 'anonymous' && previous.status !== 'anonymous')) {
      void client.cancelQueries(); client.clear();
    }
  });
}
