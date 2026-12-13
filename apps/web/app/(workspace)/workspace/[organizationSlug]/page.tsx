import type { Metadata } from "next";

export const metadata: Metadata = { title: "Overview" };

export default function Page() {
  return (
    <section className="min-w-0 space-y-6 lg:space-y-8" aria-labelledby="overview-heading">
      <h1 id="overview-heading" className="text-2xl font-semibold tracking-tight sm:text-3xl">Overview</h1>
      <div className="space-y-2 border-y border-border py-5">
        <h2 className="text-lg font-semibold">Monitoring</h2>
        <p className="text-sm text-muted-foreground">Service and incident monitoring isn’t available yet.</p>
      </div>
    </section>
  );
}
