import { useEffect, useState, type ReactNode } from 'react';
import { Badge, type Tone } from './Badge.tsx';

const reduced = () =>
  typeof matchMedia !== 'function' || matchMedia('(prefers-reduced-motion: reduce)').matches;

/** A number that counts up to `value` (about 600 ms, ease-out).  */
export function CountUp({
  value,
  format = (n: number) => String(n),
}: {
  value: number;
  format?: (n: number) => string;
}) {
  const [shown, setShown] = useState(() => (reduced() ? value : 0));
  useEffect(() => {
    if (reduced()) {
      setShown(value);
      return;
    }
    let raf = 0;
    const from = shown;
    const t0 = performance.now();
    const tick = (now: number) => {
      const t = Math.min(1, (now - t0) / 600);
      setShown(from + (value - from) * (1 - (1 - t) ** 3));
      if (t < 1) raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
    // the tween starts from whatever is on screen when `value` changes
  }, [value]);
  // One node: a hidden copy overlaps the visible one and axe then cannot measure its contrast.
  // The tween ends in 600 ms, and nothing here is a live region, so assistive tech reads the final value.
  return <>{format(Math.round(shown))}</>;
}

/** Tiny trend line. Decoration only: the number beside it carries the meaning. */
export function Sparkline({ values }: { values: number[] }) {
  if (values.length < 2) return null;
  const lo = Math.min(...values);
  const span = Math.max(...values) - lo || 1;
  const pts = values.map(
    (v, i) =>
      `${((i / (values.length - 1)) * 100).toFixed(1)},${(24 - ((v - lo) / span) * 22).toFixed(1)}`,
  );
  return (
    <svg
      className="ui-spark"
      viewBox="0 0 100 28"
      preserveAspectRatio="none"
      aria-hidden="true"
      focusable="false"
    >
      <polygon points={`0,28 ${pts.join(' ')} 100,28`} className="ui-spark-area" />
      <polyline points={pts.join(' ')} className="ui-spark-line" />
    </svg>
  );
}

export type Segment = { label: string; value: number; tone: Tone };

/** Stacked share bar with a text legend: every segment is named and counted, colour never carries it alone. */
export function SegmentBar({ segments }: { segments: Segment[] }) {
  const total = segments.reduce((s, x) => s + x.value, 0);
  return (
    <div className="ui-seg">
      <div className="ui-seg-bar" aria-hidden="true">
        {segments
          .filter((s) => s.value > 0)
          .map((s) => (
            <span key={s.label} data-tone={s.tone} style={{ flexGrow: s.value / (total || 1) }} />
          ))}
      </div>
      <ul className="ui-seg-legend">
        {segments.map((s) => (
          <li key={s.label} data-tone={s.tone}>
            {s.label} <b>{s.value}</b>
          </li>
        ))}
      </ul>
    </div>
  );
}

/** One figure card. `chip` is a short text such as "2 overdue"; its arrow glyph backs up the tone. */
export function Kpi({
  label,
  value,
  format,
  note,
  chip,
  spark,
  wide,
  children,
}: {
  label: string;
  value?: number;
  format?: (n: number) => string;
  note?: string;
  chip?: { text: string; tone: Tone };
  spark?: number[];
  wide?: boolean;
  children?: ReactNode;
}) {
  return (
    <div className="ui-kpi" data-wide={wide || undefined}>
      <dt>{label}</dt>
      <dd>
        {value !== undefined && (
          <span className="ui-kpi-value">
            <CountUp value={value} {...(format && { format })} />
          </span>
        )}
        {chip && (
          <Badge tone={chip.tone} className="ui-kpi-chip">
            {chip.text}
          </Badge>
        )}
        {note && <span className="ui-kpi-note">{note}</span>}
        {spark && <Sparkline values={spark} />}
        {children}
      </dd>
    </div>
  );
}

/** Figures above a list, computed from the rows the screen already holds. */
export function KpiStrip({ label, children }: { label: string; children: ReactNode }) {
  return (
    <dl className="ui-kpis" aria-label={label}>
      {children}
    </dl>
  );
}

/** Empty-state illustration: a car on a glowing ring. Decorative. */
export function EmptyArt() {
  return (
    <svg
      className="ui-empty-art"
      viewBox="0 0 120 80"
      aria-hidden="true"
      focusable="false"
      fill="none"
    >
      <defs>
        <linearGradient id="ui-empty-g" x1="0" y1="0" x2="1" y2="1">
          <stop offset="0" stopColor="var(--color-grad-a)" />
          <stop offset="1" stopColor="var(--color-grad-b)" />
        </linearGradient>
      </defs>
      <ellipse cx="60" cy="68" rx="46" ry="7" fill="url(#ui-empty-g)" opacity="0.22" />
      <circle cx="60" cy="36" r="30" stroke="url(#ui-empty-g)" strokeWidth="1.5" opacity="0.5" />
      <path
        d="M30 50v-8l5-11h50l5 11v8z M30 42h60 M38 50v5M82 50v5"
        stroke="url(#ui-empty-g)"
        strokeWidth="2.5"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      <circle cx="42" cy="46" r="1.8" fill="var(--color-amber)" />
      <circle cx="78" cy="46" r="1.8" fill="var(--color-amber)" />
    </svg>
  );
}
