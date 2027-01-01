import type { CSSProperties } from "react";
import { Activity, ArrowDown, ArrowRight, Bell, Cable, Database, GitMerge, HeartPulse, Layers, Radio, Server } from "lucide-react";
import { MotionScope } from "./landing-controls";
import styles from "./landing.module.css";

const signal = [
  { icon: HeartPulse, title: "Health check sent", detail: "Monitoring probes the registered endpoint.", status: "PROBE" },
  { icon: Server, title: "Failure threshold reached", detail: "The service transitions from healthy to down.", status: "DOWN" },
  { icon: Bell, title: "Alert episode opened", detail: "Repeated failures are grouped into one episode.", status: "OPEN" },
  { icon: Radio, title: "Event published", detail: "The outbox relay sends the opening event to Kafka.", status: "PUBLISHED" },
  { icon: GitMerge, title: "Incident correlated", detail: "Incident Service links the alert by workspace and service.", status: "LINKED" },
];

export function SignalTrace() {
  return (
    <figure className={styles.trace}>
      <figcaption className={styles.traceCaption}>
        <span className="inline-flex items-center gap-2 text-sm font-semibold"><Activity aria-hidden="true" className="size-4 text-primary" /> Outage event trace</span>
        <span className="font-mono text-[0.6875rem] text-muted-foreground">Illustrative</span>
      </figcaption>
      <MotionScope className={styles.traceBody}>
        <ol className={styles.traceList}>
          {signal.map(({ icon: Icon, title, detail, status }, index) => (
            <li key={title} className={styles.traceRow} style={{ "--step": index } as CSSProperties}>
              {index < signal.length - 1 && <span aria-hidden="true" className={styles.signalTrack} />}
              <span className={styles.traceIcon}><Icon aria-hidden="true" className="size-[1.125rem]" /></span>
              <div className="min-w-0">
                <p className="text-sm leading-5 font-semibold">{title}</p>
                <p className="mt-0.5 text-xs leading-relaxed text-muted-foreground">{detail}</p>
              </div>
              <span className={styles.traceStatus} aria-hidden="true">
                {status === "DOWN" ? <><span className={styles.healthy}>HEALTHY</span><span className={styles.down}>DOWN</span></> : status}
              </span>
            </li>
          ))}
        </ol>
      </MotionScope>
    </figure>
  );
}

export const lifecycle = [
  { title: "Detect", detail: "Scheduled checks capture observations and confirm a health transition at the configured threshold." },
  { title: "Alert", detail: "Open one alert episode for the failure. Repeated failures add evidence to the same episode." },
  { title: "Correlate", detail: "Link new episodes to an active automatic incident for the same workspace and service, or open one." },
  { title: "Respond", detail: "Assign an engineer, acknowledge alerts, and record decisions and investigation notes." },
  { title: "Resolve", detail: "Record a resolution summary and close the incident explicitly. Alert recovery adds evidence." },
];

export function Lifecycle() {
  return <MotionScope className={styles.lifecycle}>
    <ol className="grid gap-0 lg:grid-cols-5">
      {lifecycle.map(({ title, detail }, index) => (
        <li key={title} className={styles.lifecycleStep} style={{ "--step": index } as CSSProperties}>
          <div className="flex items-center gap-2 font-mono text-xs text-primary">
            <span className={styles.stepIndex}>{String(index + 1).padStart(2, "0")}</span>
            {index < lifecycle.length - 1 && <ArrowRight aria-hidden="true" className="hidden size-4 text-muted-foreground lg:block" />}
          </div>
          <h3 className="mt-3 text-lg font-semibold tracking-tight">{title}</h3>
          <p className="mt-2 text-sm leading-relaxed text-muted-foreground">{detail}</p>
        </li>
      ))}
    </ol>
  </MotionScope>;
}

export function ArchitectureDiagram() {
  return <figure className={styles.architectureFrame}>
    <figcaption className="flex items-center gap-2 border-b border-border px-5 py-3 text-sm font-semibold">
      <Layers aria-hidden="true" className="size-4 text-primary" /> Service and event paths
    </figcaption>
    <MotionScope className={styles.architecture}>
      <div className="px-5 py-5 sm:px-7">
        <h3 className="mb-3 flex items-center gap-2 font-mono text-xs text-muted-foreground"><Cable aria-hidden="true" className="size-4" /> Synchronous HTTP</h3>
        <ol className={styles.httpPath}>
          <li className={styles.node}>Next.js frontend</li>
          <li className={styles.connector} aria-hidden="true"><ArrowRight /><ArrowDown /></li>
          <li className={styles.node}>API Gateway</li>
          <li className={styles.connector} aria-hidden="true"><ArrowRight /><ArrowDown /></li>
          <li><ul aria-label="Gateway services" className={styles.branches}><li>Identity Service</li><li>Monitoring Service</li><li>Incident Service</li></ul></li>
        </ol>
        <p className="mt-3 text-xs leading-relaxed text-muted-foreground">Gateway routes requests. Identity verifies live sessions and workspace access.</p>
      </div>
      <div className={styles.eventLane}>
        <h3 className="mb-3 flex items-center gap-2 font-mono text-xs text-muted-foreground"><Radio aria-hidden="true" className="size-4 text-primary" /> Asynchronous alert events</h3>
        <ol className={styles.eventPath}>
          <li className={styles.node}><span>Monitoring Service</span><small>Transactional outbox</small></li>
          <li className={styles.connector} aria-hidden="true" style={{ "--step": 0 } as CSSProperties}><ArrowRight /><ArrowDown /></li>
          <li className={styles.node}><span>Apache Kafka</span><small>Alert lifecycle topic</small></li>
          <li className={styles.connector} aria-hidden="true" style={{ "--step": 1 } as CSSProperties}><ArrowRight /><ArrowDown /></li>
          <li className={styles.node}><span>Incident Service</span><small>Transactional inbox</small></li>
        </ol>
        <p className="mt-3 text-xs leading-relaxed text-muted-foreground">The relay waits for Kafka acknowledgement. Incident Service commits the inbox before acknowledging the delivery.</p>
      </div>
      <div className="grid gap-4 px-5 py-5 sm:grid-cols-2 sm:px-7">
        <div className="flex items-start gap-2"><Database aria-hidden="true" className="mt-0.5 size-4 shrink-0 text-primary" /><div><h3 className="text-sm font-semibold">PostgreSQL</h3><p className="mt-1 text-xs leading-relaxed text-muted-foreground">Separate databases for Identity, Monitoring, and Incident.</p></div></div>
        <div className="flex items-start gap-2"><Layers aria-hidden="true" className="mt-0.5 size-4 shrink-0 text-primary" /><div><h3 className="text-sm font-semibold">Redis</h3><p className="mt-1 text-xs leading-relaxed text-muted-foreground">Distributed rate limits and optional Monitoring metadata cache.</p></div></div>
      </div>
    </MotionScope>
  </figure>;
}
