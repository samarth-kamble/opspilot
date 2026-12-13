import type { ReactNode } from "react";

export function SettingsSection({ id, title, children }: { id: string; title: string; children: ReactNode }) {
  return (
    <section aria-labelledby={id} className="grid min-w-0 gap-4 py-6 first:pt-0 lg:grid-cols-[minmax(10rem,1fr)_minmax(0,3fr)] lg:gap-10 lg:py-8">
      <h2 id={id} className="text-base font-semibold">{title}</h2>
      <div className="min-w-0">{children}</div>
    </section>
  );
}
