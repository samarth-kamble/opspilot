"use client";

import { useState, useSyncExternalStore } from "react";
import { createFragmentStore } from "@/lib/auth/fragment";

export function useLinkFragment(field: 'token' | 'code') {
  const [store] = useState(() => createFragmentStore(field));
  return { state: useSyncExternalStore(store.subscribe, store.snapshot, store.serverSnapshot), clear: store.clear };
}
