import { Kpi, KpiStrip, SegmentBar } from '@erp/ui';
import type { Invoice, Page } from './api';
import { STATUS_LABEL, TONE, cents } from './format';

const eur = new Intl.NumberFormat('en-IE', {
  style: 'currency',
  currency: 'EUR',
  maximumFractionDigits: 0,
});
// ponytail: cents fit a Number for display (page of 20 rows); the sums themselves are exact bigint.
const money = (c: bigint) => Number(c) / 100;
const formatEur = (n: number) => eur.format(n);

/** Figures from the page already on screen: no extra request. They describe the rows shown. */
export default function Kpis({ data }: { data: Page<Invoice> }) {
  const rows = data.items;
  const open = rows.reduce((s, i) => s + cents(i.outstanding), 0n);
  const overdue = rows.filter((i) => i.status === 'OVERDUE');
  const overdueSum = overdue.reduce((s, i) => s + cents(i.outstanding), 0n);
  const fees = rows.reduce((s, i) => s + cents(i.lateFees), 0n);
  return (
    <KpiStrip label="Invoice summary">
      <Kpi
        label="Outstanding"
        note={`${data.total} invoices${rows.length < data.total ? `, ${rows.length} on this page` : ''}`}
        value={money(open)}
        format={formatEur}
        spark={rows.map((i) => Number(cents(i.amount)))}
        {...(overdue.length > 0
          ? { chip: { text: `${overdue.length} overdue`, tone: 'danger' as const } }
          : { chip: { text: 'None overdue', tone: 'success' as const } })}
      />
      <Kpi
        label="Overdue amount"
        value={money(overdueSum)}
        format={formatEur}
        note={`${eur.format(money(fees))} late fees`}
      />
      <Kpi label="Status on this page" wide>
        <SegmentBar
          segments={(Object.keys(STATUS_LABEL) as Invoice['status'][]).map((s) => ({
            label: STATUS_LABEL[s],
            value: rows.filter((i) => i.status === s).length,
            tone: TONE[s],
          }))}
        />
      </Kpi>
    </KpiStrip>
  );
}
