import { Kpi, KpiStrip, SegmentBar } from '@erp/ui';
import type { Contract, Page } from './api';
import { STATUS_LABEL, TONE } from './format';

const eur = new Intl.NumberFormat('en-IE', {
  style: 'currency',
  currency: 'EUR',
  maximumFractionDigits: 0,
});

/** Figures from the page already on screen: no extra request. They describe the rows shown. */
export default function Kpis({ data }: { data: Page<Contract> }) {
  const rows = data.items;
  const signed = rows.filter((c) => c.status === 'SIGNED');
  // ponytail: Number() sums are exact enough for display; the backend owns the real money maths.
  const monthly = signed.reduce((s, c) => s + Number(c.monthlyPayment), 0);
  const term = Math.round(rows.reduce((s, c) => s + c.termMonths, 0) / rows.length);
  return (
    <KpiStrip label="Contract summary">
      <Kpi
        label="Contracts"
        value={data.total}
        note={`${term} months average term${rows.length < data.total ? `, ${rows.length} on this page` : ''}`}
        {...(signed.length > 0 && {
          chip: { text: `${signed.length} signed`, tone: 'success' as const },
        })}
      />
      <Kpi
        label="Monthly income, signed"
        value={monthly}
        format={(n) => eur.format(n)}
        spark={signed.map((c) => Number(c.monthlyPayment))}
      />
      <Kpi label="Status on this page" wide>
        <SegmentBar
          segments={(Object.keys(STATUS_LABEL) as Contract['status'][]).map((s) => ({
            label: STATUS_LABEL[s],
            value: rows.filter((c) => c.status === s).length,
            tone: TONE[s],
          }))}
        />
      </Kpi>
    </KpiStrip>
  );
}
