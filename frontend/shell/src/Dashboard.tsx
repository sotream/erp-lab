import { useEffect, useState, type CSSProperties } from 'react';
import { Link } from 'react-router';
import { apiFetch, type User } from '@erp/auth';
import { Icon } from '@erp/icons';
import { Badge, CountUp, TableRegion, useScreenTitle, type Tone } from '@erp/ui';
import type { RemoteEntry } from './manifest';

// Everything here comes from list endpoints the modules already serve (first page of up to 100 rows).
// A module the user may not open, or a request that fails, simply leaves its widgets out.
type Invoice = {
  id: string;
  customerName: string;
  installment?: number;
  installments?: number;
  kind?: string;
  dueDate: string;
  amount: string;
  lateFees: string;
  paid: string;
  outstanding: string;
  status: 'SCHEDULED' | 'ISSUED' | 'OVERDUE' | 'PAID' | 'VOID';
};
type Vehicle = { id: string; make: string; model: string; status: string };
type Application = {
  id: string;
  vehicle: { make: string; model: string };
  score: number;
};
type Item = {
  key: string;
  icon: string;
  bad: boolean;
  title: string;
  sub: string;
  tag: string;
  amount?: string;
  due?: string;
};
type Data = { invoices?: Invoice[]; vehicles?: Vehicle[]; applications?: Application[] };

const eur = new Intl.NumberFormat('en-IE', { style: 'currency', currency: 'EUR' });
const money = (n: number) => eur.format(n);
const cents = (v: string) => Math.round(Number(v) * 100);
const DAY = 86_400_000;

async function load<T>(url: string): Promise<T[] | undefined> {
  try {
    const r = await apiFetch(url);
    if (!r.ok) return undefined;
    const d = (await r.json()) as { items?: T[] };
    return Array.isArray(d.items) ? d.items : undefined;
  } catch {
    return undefined;
  }
}

function useDashboardData(entries: RemoteEntry[]): Data {
  const [data, setData] = useState<Data>({});
  const has = (n: string) => entries.some((e) => e.name === n);
  const [billing, fleet, customers] = [has('billing'), has('fleet'), has('customers')];
  useEffect(() => {
    let live = true;
    const put = (d: Data) => live && setData((o) => ({ ...o, ...d }));
    if (billing)
      void load<Invoice>('/api/billing/invoices?size=100').then((invoices) => put({ invoices }));
    if (fleet)
      void load<Vehicle>('/api/fleet/vehicles?size=100').then((vehicles) => put({ vehicles }));
    if (customers)
      void load<Application>('/api/applications?status=IN_REVIEW&size=5').then((applications) =>
        put({ applications }),
      );
    return () => {
      live = false;
    };
  }, [billing, fleet, customers]);
  return data;
}

const TONE: Record<Invoice['status'], Tone> = {
  SCHEDULED: 'neutral',
  ISSUED: 'info',
  OVERDUE: 'danger',
  PAID: 'success',
  VOID: 'neutral',
};
const STATUS_LABEL: Record<Invoice['status'], string> = {
  SCHEDULED: 'Scheduled',
  ISSUED: 'Issued',
  OVERDUE: 'Overdue',
  PAID: 'Paid',
  VOID: 'Void',
};
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

function greeting(now: Date) {
  const h = now.getHours();
  return h < 12 ? 'Good morning' : h < 18 ? 'Good afternoon' : 'Good evening';
}

function Big({ value }: { value: number }) {
  const [int = '0', frac = '00'] = value.toFixed(2).split('.');
  return (
    <>
      <sup>€</sup>
      <CountUp value={Number(int)} format={(n) => n.toLocaleString('en-IE')} />
      <span className="cents">.{frac}</span>
    </>
  );
}

function invoiceLabel(i: Invoice) {
  if (i.kind && i.kind !== 'INSTALLMENT') return i.kind.charAt(0) + i.kind.slice(1).toLowerCase();
  return `${i.installment} of ${i.installments}`;
}

function BilledChart({ invoices }: { invoices: Invoice[] }) {
  const by = new Map<string, { billed: number; collected: number }>();
  for (const i of invoices) {
    if (i.status === 'VOID') continue;
    const k = i.dueDate.slice(0, 7);
    const m = by.get(k) ?? { billed: 0, collected: 0 };
    m.billed += cents(i.amount) + cents(i.lateFees);
    m.collected += cents(i.paid);
    by.set(k, m);
  }
  const rows = [...by.entries()].sort(([a], [b]) => a.localeCompare(b)).slice(-6);
  if (rows.length < 2) return null;
  const max = Math.max(1, ...rows.map(([, m]) => m.billed)) / 100;
  const top = Math.ceil(max / 250) * 250 || 250;
  const X0 = 52;
  const X1 = 624;
  const Y0 = 196;
  const Y1 = 18;
  const x = (n: number) => X0 + ((X1 - X0) * n) / (rows.length - 1);
  const y = (v: number) => Y0 - ((Y0 - Y1) * v) / 100 / top;
  const line = (f: 'billed' | 'collected') =>
    rows.map(([, m], n) => `${n ? 'L' : 'M'}${x(n).toFixed(1)} ${y(m[f]).toFixed(1)}`).join('');
  const years = new Set(rows.map(([k]) => k.slice(0, 4))).size > 1;
  const grid = [0, 1, 2, 3, 4].map((n) => (top * n) / 4);
  return (
    <div className="chart">
      <svg
        viewBox="0 0 640 230"
        role="img"
        aria-label={`Billed versus collected per month, ${rows[0]![0]} to ${rows.at(-1)![0]}, in euro`}
      >
        <defs>
          <linearGradient id="billed-fill" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0" stopColor="var(--color-data)" stopOpacity=".2" />
            <stop offset="1" stopColor="var(--color-data)" stopOpacity="0" />
          </linearGradient>
        </defs>
        <g className="g">
          {grid.map((v) => (
            <path key={v} d={`M${X0} ${y(v * 100)}H${X1}`} />
          ))}
        </g>
        <g textAnchor="end">
          {grid.map((v) => (
            <text key={v} x={X0 - 10} y={y(v * 100) + 4}>
              {v.toLocaleString('en-IE')}
            </text>
          ))}
        </g>
        <g textAnchor="middle">
          {rows.map(([k], n) => (
            <text key={k} x={x(n)} y="218">
              {MONTHS[Number(k.slice(5, 7)) - 1]}
              {years ? ` ${k.slice(2, 4)}` : ''}
            </text>
          ))}
        </g>
        <path className="ln2" d={line('collected')} />
        <path className="area" d={`${line('billed')}L${X1} ${Y0}L${X0} ${Y0}z`} />
        <path className="ln" d={line('billed')} />
      </svg>
    </div>
  );
}

const ring = (parts: { v: number; color: string }[], total: number) => {
  const C = 2 * Math.PI * 34;
  let off = 0;
  return parts.map(({ v, color }) => {
    const len = (v / total) * C;
    const el = (
      <circle
        key={color}
        className="k"
        cx="48"
        cy="48"
        r="34"
        stroke={color}
        strokeDasharray={`${Math.max(0, len - 2)} ${C}`}
        strokeDashoffset={-off}
      />
    );
    off += len;
    return el;
  });
};

function figures({ invoices, vehicles, applications }: Data, now: Date) {
  const open = invoices?.filter((i) => i.status === 'ISSUED' || i.status === 'OVERDUE') ?? [];
  const receivables = open.reduce((s, i) => s + cents(i.outstanding), 0) / 100;
  const overdue = open.filter((i) => i.status === 'OVERDUE');
  const overdueSum = overdue.reduce((s, i) => s + cents(i.outstanding), 0) / 100;
  const fees = overdue.reduce((s, i) => s + cents(i.lateFees), 0) / 100;
  const upcoming = (invoices ?? [])
    .filter((i) => i.status === 'ISSUED' || i.status === 'SCHEDULED')
    .sort((a, b) => a.dueDate.localeCompare(b.dueDate))
    .slice(0, 5);
  const inService = vehicles?.filter((v) => v.status === 'IN_SERVICE') ?? [];
  const leased = vehicles?.filter((v) => v.status === 'LEASED').length ?? 0;
  const stock = vehicles?.filter((v) => v.status === 'IN_STOCK').length ?? 0;
  const fleetTotal = leased + inService.length + stock;
  const attention: Item[] = [
    ...overdue.map((i) => ({
      key: i.id,
      icon: 'receipt',
      bad: true,
      title: i.customerName,
      sub: `Installment ${invoiceLabel(i)} · ${Math.max(
        1,
        Math.floor((now.getTime() - Date.parse(i.dueDate)) / DAY),
      )} days overdue`,
      amount: money(Number(i.outstanding)),
      due: `due ${i.dueDate.slice(5)}`,
      tag: 'Billing',
    })),
    ...inService.map((v) => ({
      key: v.id,
      icon: 'wrench',
      bad: false,
      title: `${v.make} ${v.model}`,
      sub: 'In service',
      tag: 'Fleet',
    })),
    ...(applications ?? []).map((a) => ({
      key: a.id,
      icon: 'users',
      bad: false,
      title: `${a.vehicle.make} ${a.vehicle.model}`,
      sub: `Credit decision pending · score ${a.score}`,
      tag: 'Credit',
    })),
  ].slice(0, 6);
  return {
    open,
    receivables,
    overdue,
    overdueSum,
    fees,
    upcoming,
    inService,
    leased,
    stock,
    fleetTotal,
    attention,
  };
}

function AttentionCard({ attention }: { attention: Item[] }) {
  return (
    <section className="card" aria-labelledby="attention-h">
      <div className="card-h">
        <h2 id="attention-h">Needs attention</h2>
        <span className="sub">{attention.length} items</span>
      </div>
      {attention.length === 0 ? (
        <p className="card-empty">All clear.</p>
      ) : (
        <ul className="list">
          {attention.map((a) => (
            <li key={a.key}>
              <span className={`ico${a.bad ? ' bad' : ''}`}>
                <Icon name={a.icon} />
              </span>
              <div>
                <b>{a.title}</b>
                <small>{a.sub}</small>
              </div>
              <div className="r num">
                {a.amount ? (
                  <>
                    <b>{a.amount}</b>
                    <small>{a.due}</small>
                  </>
                ) : (
                  <span className="tag">{a.tag}</span>
                )}
              </div>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function UpcomingCard({ upcoming }: { upcoming: Invoice[] }) {
  return (
    <section className="card" aria-labelledby="upcoming-h">
      <div className="card-h">
        <h2 id="upcoming-h">Upcoming installments</h2>
        <Link className="link" to="/billing">
          All invoices <Icon name="arrow-right" />
        </Link>
      </div>
      <TableRegion prefix="dash" caption="Next unpaid installments">
        <thead>
          <tr>
            <th>Customer</th>
            <th>Installment</th>
            <th>Due</th>
            <th className="r">Amount</th>
            <th>Status</th>
          </tr>
        </thead>
        <tbody>
          {upcoming.map((i) => (
            <tr key={i.id}>
              <td>
                <div className="who">
                  <span className="av" aria-hidden="true">
                    {i.customerName
                      .split(/\s+/)
                      .slice(0, 2)
                      .map((w) => w[0])
                      .join('')
                      .toUpperCase()}
                  </span>
                  {i.customerName}
                </div>
              </td>
              <td className="mono">{invoiceLabel(i)}</td>
              <td className="mono">{i.dueDate}</td>
              <td className="r num amt">{money(Number(i.outstanding))}</td>
              <td>
                <Badge tone={TONE[i.status]}>{STATUS_LABEL[i.status]}</Badge>
              </td>
            </tr>
          ))}
        </tbody>
      </TableRegion>
    </section>
  );
}

export function Dashboard({
  user,
  entries,
  counts,
  now = new Date(),
}: {
  user: User;
  entries: RemoteEntry[];
  counts: Record<string, number>;
  now?: Date;
}) {
  const { titleRef } = useScreenTitle('Overview');
  const { invoices, vehicles, applications } = useDashboardData(entries);
  const {
    open,
    receivables,
    overdue,
    overdueSum,
    fees,
    upcoming,
    inService,
    leased,
    stock,
    fleetTotal,
    attention,
  } = figures({ invoices, vehicles, applications }, now);
  const attentionKnown = invoices || vehicles || applications;
  const first = user.name.split(/\s+/)[0] ?? user.name;
  const date = now.toLocaleDateString('en-GB', {
    weekday: 'long',
    day: 'numeric',
    month: 'long',
    year: 'numeric',
  });
  const chart = invoices ? <BilledChart invoices={invoices} /> : null;
  const hero = invoices !== undefined;
  return (
    <div className="dash">
      <div className="head">
        <div>
          <div className="eyebrow">{date}</div>
          <h1 ref={titleRef}>
            {greeting(now)}, {first}
          </h1>
          {attentionKnown && (
            <p>
              {attention.length === 0
                ? 'Nothing needs attention today.'
                : `${attention.length} ${attention.length === 1 ? 'item needs' : 'items need'} attention today.`}
            </p>
          )}
        </div>
      </div>

      {(hero || fleetTotal > 0) && (
        <div className={`hero${hero ? '' : ' solo'}`}>
          {hero && (
            <section className="card hero-main" aria-label="Outstanding receivables">
              <div className="lbl">
                <Icon name="receipt" />
                Outstanding receivables
              </div>
              <div className="big">
                <Big value={receivables} />
              </div>
              <div className="meta">
                across {open.length} {open.length === 1 ? 'invoice' : 'invoices'}
              </div>
              {chart && (
                <>
                  <div className="legend" aria-hidden="true">
                    <span>
                      <i />
                      Billed
                    </span>
                    <span>
                      <i className="d" />
                      Collected
                    </span>
                  </div>
                  {chart}
                </>
              )}
            </section>
          )}
          <div className="stack">
            {hero && (
              <section className="card stat" aria-label="Overdue">
                <div>
                  <div className="lbl">
                    <Icon name="receipt" />
                    Overdue
                  </div>
                  <div className={`v${overdue.length ? ' bad' : ''}`}>
                    <Big value={overdueSum} />
                  </div>
                  <p>
                    {overdue.length} {overdue.length === 1 ? 'invoice' : 'invoices'}
                    {fees > 0 && `, incl. ${money(fees)} late fees`}
                  </p>
                </div>
                {entries.some((e) => e.name === 'billing') && (
                  <Link className="link" to="/billing">
                    Open billing <Icon name="arrow-right" />
                  </Link>
                )}
              </section>
            )}
            {fleetTotal > 0 && (
              <section className="card stat" aria-label="Fleet utilisation">
                <div className="lbl">
                  <Icon name="car" />
                  Fleet utilisation
                </div>
                <div className="row">
                  <svg
                    className="ring"
                    viewBox="0 0 96 96"
                    role="img"
                    aria-label={`${leased} leased, ${inService.length} in service, ${stock} in stock`}
                  >
                    <g transform="rotate(-90 48 48)">
                      <circle className="t" cx="48" cy="48" r="34" />
                      {ring(
                        [
                          { v: leased, color: 'var(--color-data)' },
                          { v: inService.length, color: 'var(--color-amber)' },
                        ],
                        fleetTotal,
                      )}
                    </g>
                    <text x="48" y="55" textAnchor="middle">
                      {Math.round((leased / fleetTotal) * 100)}%
                    </text>
                  </svg>
                  <ul className="dl">
                    <li>
                      <i />
                      Leased<b>{leased}</b>
                    </li>
                    <li>
                      <i style={{ background: 'var(--color-amber)' }} />
                      In service<b>{inService.length}</b>
                    </li>
                    <li>
                      <i style={{ background: 'var(--color-rule-strong)' }} />
                      In stock<b>{stock}</b>
                    </li>
                  </ul>
                </div>
              </section>
            )}
          </div>
        </div>
      )}

      {(attentionKnown || upcoming.length > 0) && (
        <div className="cols">
          {attentionKnown && <AttentionCard attention={attention} />}
          {upcoming.length > 0 && <UpcomingCard upcoming={upcoming} />}
        </div>
      )}

      <h2 className="tiles-h">Select a module</h2>
      <ul className="module-cards">
        {entries.map((e, n) => (
          <li key={e.name} style={{ '--i': n } as CSSProperties}>
            <Link to={e.route}>
              <span className="module-card-icon">
                <Icon name={e.icon} />
              </span>
              <span className="module-card-label">{e.label}</span>
              {e.description && <span className="module-card-text">{e.description}</span>}
              {e.count && counts[e.name] !== undefined && (
                <span className="module-card-count">
                  <strong>
                    <CountUp value={counts[e.name] ?? 0} />
                  </strong>{' '}
                  {e.count.label}
                </span>
              )}
              <span className="module-card-open">
                Open module <Icon name="arrow-up-right" />
              </span>
            </Link>
          </li>
        ))}
      </ul>
    </div>
  );
}
