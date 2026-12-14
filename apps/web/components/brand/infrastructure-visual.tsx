/** Conceptual service topology, not live telemetry or a product screenshot. */
export function InfrastructureVisual() {
  return (
    <svg viewBox="0 0 560 420" className="absolute inset-0 h-full w-full" role="img" aria-labelledby="topology-title topology-description">
      <title id="topology-title">Connected service boundaries</title>
      <desc id="topology-description">A conceptual network connects an API gateway, Identity and other service boundaries. This is an illustration, not live system status.</desc>
      <g fill="none" className="stroke-border" strokeWidth="1">
        <path d="M40 230 280 90 520 230 280 370Z M40 270 280 130 520 270 M100 195 340 335 M160 160 400 300 M220 125 460 265 M100 265 340 125 M160 300 400 160 M220 335 460 195" />
        <path d="M280 90v280 M40 230v40l240 140 240-140v-40" strokeDasharray="3 5" />
      </g>
      <g fill="none" className="stroke-primary" strokeWidth="1.5">
        <path className="auth-topology-link" pathLength={1} d="M160 210 280 280 400 210 M280 280v-130 M160 210v-36 M400 210v-36" />
        <circle cx="280" cy="280" r="4" className="auth-topology-junction fill-primary" />
      </g>
      {[
        { x: 120, y: 146, label: "GATEWAY", accent: false },
        { x: 240, y: 76, label: "IDENTITY", accent: true },
        { x: 360, y: 146, label: "SERVICES", accent: false },
      ].map(({ x, y, label, accent }) => (
        <g key={label} transform={`translate(${x} ${y})`}>
          <path d="m0 28 40-23 40 23v55L40 106 0 83Z" className="fill-card stroke-border" strokeWidth="1.5" />
          <path d="m0 28 40 23 40-23 M40 51v55" fill="none" className={accent ? "stroke-primary" : "stroke-border"} strokeWidth="1.5" />
          <path d="m24 28 16-9 16 9-16 9Z" className={accent ? "fill-primary" : "fill-secondary"} />
          <path d="m10 48 18 10 M10 57l18 10 M52 65l16-9" className="stroke-muted-foreground" fill="none" />
          <text x="40" y="132" textAnchor="middle" className="fill-muted-foreground font-mono text-[10px] tracking-widest">{label}</text>
        </g>
      ))}
    </svg>
  );
}
