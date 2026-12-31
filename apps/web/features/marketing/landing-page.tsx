import Link from "next/link";
import { ArrowDown, ArrowRight, ArrowUpRight, Bell, CircleCheck, ClipboardList, Fingerprint, GitBranch, Radio, Server } from "lucide-react";
import { Logo } from "@/components/brand/logo";
import { Button } from "@/components/ui/button";
import { LandingThemeControl, MobileNavigation } from "./landing-controls";
import { repositoryUrl, sectionLinks } from "./navigation";
import { ArchitectureDiagram, Lifecycle, SignalTrace } from "./signal-diagrams";
import styles from "./landing.module.css";

const capabilities = [
  { icon: Server, title: "Monitor registered services", detail: "Configure HTTP probes and thresholds. Inspect current health and observation history when a target degrades." },
  { icon: Bell, title: "Bring alerts into one workspace", detail: "Review alerts from health checks and external webhooks. Acknowledge an alert independently of its firing or recovered state." },
  { icon: ClipboardList, title: "Coordinate the response", detail: "Assign ownership, track status, and keep linked alerts and investigation notes in the incident timeline." },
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
      <header className="border-b border-border">
        <div className={styles.nav}>
          <Logo />
          <nav aria-label="Primary navigation" className="hidden items-center gap-6 lg:flex">
            {sectionLinks.map(({ href, label }) => <a key={href} href={href} className={navClass}>{label}</a>)}
            <a href={repositoryUrl} className={navClass}>GitHub <ArrowUpRight aria-hidden="true" className="inline size-3" /></a>
          </nav>
          <div className="flex items-center gap-2">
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
              <p className={styles.heroLabel}><Radio aria-hidden="true" className="size-4 text-primary" /> The Incident Control Room</p>
              <h1 id="hero-title">From service failure to <span className="text-primary">incident response.</span></h1>
              <p className="mt-5 max-w-md text-base leading-7 text-muted-foreground sm:text-lg">
                Monitor distributed services, detect outages, and coordinate incident response from a single operational workspace.
              </p>
              <div className="mt-7 flex flex-wrap items-center gap-3">
                <StartButton />
                <Button className="h-11 px-3" variant="ghost" nativeButton={false} render={<a href="#architecture" />}>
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
              <h2 id="platform-title" className={styles.heading}>The evidence behind every incident.</h2>
              <p className={styles.intro}>Follow a failed check from its first observation through the alert episode and the investigation it starts.</p>
              <figure className={styles.evidence}>
                <figcaption className="font-mono text-xs text-muted-foreground">Incident evidence trail</figcaption>
                <ol className="mt-4 divide-y divide-border">
                  <li className="flex items-center gap-3 py-3"><Server aria-hidden="true" className="size-4 shrink-0 text-primary" /><span>Health observations</span></li>
                  <li className="flex items-center gap-3 py-3"><Bell aria-hidden="true" className="size-4 shrink-0 text-primary" /><span>Linked alert episodes</span></li>
                  <li className="flex items-center gap-3 py-3"><ClipboardList aria-hidden="true" className="size-4 shrink-0 text-primary" /><span>Timeline and investigation notes</span></li>
                </ol>
              </figure>
            </div>
            <dl className="divide-y divide-border border-y border-border">
              {capabilities.map(({ icon: Icon, title, detail }) => (
                <div key={title} className="grid grid-cols-[1.5rem_minmax(0,1fr)] gap-x-4 py-5 sm:py-7">
                  <Icon aria-hidden="true" className="mt-1 size-5 text-primary" />
                  <div><dt className="text-lg font-semibold tracking-tight">{title}</dt><dd className="mt-2 max-w-lg text-sm leading-6 text-muted-foreground">{detail}</dd></div>
                </div>
              ))}
            </dl>
          </div>
        </section>

        <section aria-labelledby="lifecycle-title" className={styles.band}>
          <div className={styles.section}>
            <h2 id="lifecycle-title" className={styles.heading}>From detection to resolution.</h2>
            <div className="mt-7"><Lifecycle /></div>
          </div>
        </section>

        <section id="architecture" aria-labelledby="architecture-title" className={styles.section}>
          <div className={styles.sectionIntro}>
            <h2 id="architecture-title" className={styles.heading}>How requests and events move.</h2>
            <p className={styles.intro}>Gateway handles synchronous requests. Durable alert events flow through Kafka so incident correlation can proceed asynchronously.</p>
          </div>
          <ArchitectureDiagram />
        </section>

        <section id="security" aria-labelledby="security-title" className={styles.band}>
          <div className={styles.section}>
            <div className={styles.security}>
              <div>
                <Fingerprint aria-hidden="true" className="mb-5 size-7 text-primary" />
                <h2 id="security-title" className={styles.heading}>Security and reliability.</h2>
                <p className={styles.intro}>Workspace controls protect access. Leases, retries, and durable event storage keep work recoverable.</p>
              </div>
              <dl className="divide-y divide-border border-y border-border">
                {safeguards.map(({ title, detail }) => (
                  <div key={title} className="grid grid-cols-[1rem_minmax(0,1fr)] gap-x-3 py-4">
                    <CircleCheck aria-hidden="true" className="mt-0.5 size-4 text-primary" />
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
            <h2 id="start-title" className={styles.heading}>Put your first service under watch.</h2>
            <p className={styles.intro}>Create a workspace and register an endpoint to start monitoring.</p>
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
