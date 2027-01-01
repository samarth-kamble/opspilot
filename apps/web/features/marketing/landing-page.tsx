import Link from "next/link";
import { ArrowDown, ArrowRight, ArrowUpRight, Bell, ClipboardList, GitBranch, Server, ShieldCheck } from "lucide-react";
import { Logo } from "@/components/brand/logo";
import { Button } from "@/components/ui/button";
import { LandingThemeControl, MobileNavigation } from "./landing-controls";
import { repositoryUrl, sectionLinks } from "./navigation";
import { ArchitectureDiagram, Lifecycle, SignalTrace } from "./signal-diagrams";
import styles from "./landing.module.css";

const capabilities = [
  { icon: Server, title: "Monitor registered services", detail: "Compare current health with recorded observations and check the threshold behind a state change." },
  { icon: Bell, title: "Trace the alert episode", detail: "Review health-check and webhook alerts together. Acknowledgement tracks who has seen the alert independently of recovery." },
  { icon: ClipboardList, title: "Keep a record of the response", detail: "Assign ownership, track status, and keep linked alerts and investigation notes in the incident timeline." },
];

const safeguards = [
  { title: "Workspace authorization", detail: "Live session validation, tenant isolation, and role-based access protect each workspace." },
  { title: "Authenticated webhooks", detail: "External producers use rotating integration credentials with hashes stored server-side." },
  { title: "Bounded HTTP dependencies", detail: "Circuit breakers and bulkheads isolate upstream failures. Redis backs distributed rate limiting." },
  { title: "Distributed scheduling", detail: "PostgreSQL leases distribute health checks. Fencing prevents stale workers from completing reclaimed work." },
  { title: "Durable alert delivery", detail: "Outbox capture and inbox persistence survive retries. Event identity deduplication and idempotent correlation protect business effects under at-least-once delivery." },
];

const navClass = "rounded-sm text-sm font-medium text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-ring";

function StartButton() {
  return <Button className="h-11 gap-2 px-4" nativeButton={false} render={<Link href="/register" />}>
    Get started <ArrowRight aria-hidden="true" className="size-4" />
  </Button>;
}

export function LandingPage() {
  return (
    <div className={styles.page}>
      <a href="#main" className="sr-only focus:not-sr-only focus:absolute focus:z-30 focus:m-3 focus:rounded-md focus:bg-background focus:p-3">Skip to content</a>
      <header className={styles.header}>
        <div className={styles.nav}>
          <Logo />
          <nav aria-label="Primary navigation" className="hidden items-center gap-6 lg:flex">
            {sectionLinks.map(({ href, label }) => <a key={href} href={href} className={navClass}>{label}</a>)}
            <a href={repositoryUrl} className={navClass}>GitHub <ArrowUpRight aria-hidden="true" className="inline size-3" /></a>
          </nav>
          <div className="flex items-center justify-end gap-2">
            <LandingThemeControl />
            <div className="hidden items-center gap-3 lg:flex">
              <Link href="/login" className={navClass}>Sign in</Link>
              <Button nativeButton={false} render={<Link href="/register" />}>Get started</Button>
            </div>
            <div className="lg:hidden"><MobileNavigation /></div>
          </div>
        </div>
      </header>

      <main id="main" tabIndex={-1}>
        <section aria-labelledby="hero-title" className={styles.hero}>
          <div className={styles.heroInner}>
            <div className={styles.heroCopy}>
              <p className={styles.heroLabel}>The Incident Control Room</p>
              <h1 id="hero-title"><span>From service failure</span>{" "}<span>to incident response.</span></h1>
              <p className={styles.heroDescription}>
                Monitor distributed services, detect outages, and coordinate incident response from a single operational workspace.
              </p>
              <div className={styles.heroActions}>
                <StartButton />
                <Button className="h-11 px-4" variant="outline" nativeButton={false} render={<a href="#architecture" />}>
                  Explore architecture <ArrowDown aria-hidden="true" className="size-4" />
                </Button>
              </div>
            </div>
            <SignalTrace />
          </div>
        </section>

        <section id="platform" aria-labelledby="platform-title" className={styles.section}>
          <div className={styles.editorial}>
            <div>
              <h2 id="platform-title" className={styles.heading}>An incident with context.</h2>
              <p className={styles.intro}>See what changed, which alerts are linked, and what the responders did.</p>
            </div>
            <dl className={styles.capabilities}>
              {capabilities.map(({ icon: Icon, title, detail }) => (
                <div key={title} className={styles.capability}>
                  <Icon aria-hidden="true" className="mt-1 size-5 text-primary" />
                  <div><dt className="text-lg font-semibold tracking-tight">{title}</dt><dd className="mt-2 max-w-lg text-sm leading-6 text-muted-foreground">{detail}</dd></div>
                </div>
              ))}
            </dl>
          </div>
        </section>

        <section aria-labelledby="lifecycle-title" className={styles.band}>
          <div className={styles.section}>
            <h2 id="lifecycle-title" className={styles.heading}>The incident lifecycle.</h2>
            <Lifecycle />
          </div>
        </section>

        <section id="architecture" aria-labelledby="architecture-title" className={styles.section}>
          <div className={styles.sectionIntro}>
            <h2 id="architecture-title" className={styles.heading}>Inside OpsPilot.</h2>
            <p className={styles.intro}>Follow the request path from the workspace and the event path from Monitoring to Incident Service.</p>
          </div>
          <ArchitectureDiagram />
        </section>

        <section id="security" aria-labelledby="security-title" className={styles.band}>
          <div className={styles.section}>
            <div className={styles.security}>
              <div>
                <h2 id="security-title" className={styles.heading}>Security and reliability.</h2>
                <p className={styles.intro}>Controls at the request boundary and throughout event processing.</p>
              </div>
              <dl className="divide-y divide-border border-y border-border">
                {safeguards.map(({ title, detail }) => (
                  <div key={title} className="grid grid-cols-[1rem_minmax(0,1fr)] gap-x-3 py-4">
                    <ShieldCheck aria-hidden="true" className="mt-0.5 size-4 text-primary" />
                    <div><dt className="text-sm font-semibold">{title}</dt><dd className="mt-1 text-sm leading-6 text-muted-foreground">{detail}</dd></div>
                  </div>
                ))}
              </dl>
            </div>
          </div>
        </section>

        <section aria-labelledby="planned-title" className={styles.roadmap}>
          <GitBranch aria-hidden="true" className="mt-1 size-5 shrink-0 text-primary" />
          <div>
            <h2 id="planned-title" className="font-semibold">Planned: AI-assisted investigation</h2>
            <p className="mt-1 max-w-2xl text-sm leading-6 text-muted-foreground">Future work includes retrieval-augmented generation, evidence-grounded root cause hypotheses, and MCP tool integration.</p>
          </div>
        </section>

        <section aria-labelledby="start-title" className={styles.closing}>
          <div>
            <h2 id="start-title" className={styles.heading}>Start monitoring your first service.</h2>
            <p className={styles.intro}>Create a workspace and register a health endpoint.</p>
          </div>
          <StartButton />
        </section>
      </main>

      <footer className="border-t border-border">
        <div className={styles.footer}>
          <Logo />
          <nav aria-label="Footer navigation" className="flex flex-wrap gap-x-5 gap-y-3">
            {sectionLinks.map(({ href, label }) => <a key={href} href={href} className={navClass}>{label}</a>)}
            <a href={repositoryUrl} className={navClass}>GitHub</a>
            <Link href="/login" className={navClass}>Sign in</Link>
            <Link href="/register" className={navClass}>Get started</Link>
          </nav>
        </div>
      </footer>
    </div>
  );
}
