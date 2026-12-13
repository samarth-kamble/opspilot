import type { Metadata } from "next";

export const metadata: Metadata = { title: "Overview" };

export default function Page() {
  return (
    <section className="space-y-5" aria-labelledby="overview-heading">
      <h1 id="overview-heading" className="text-2xl font-semibold tracking-tight">Overview</h1>
      <p className="border-t border-border pt-5 text-sm text-muted-foreground">
        Monitoring and incident views aren’t available yet.
      </p>
    </section>
  );
}
