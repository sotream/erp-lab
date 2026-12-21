import { Kpi, KpiStrip, SegmentBar } from '@erp/ui';
import type { Customer, Page } from './api';

/** Figures from the page already on screen: no extra request. They describe the rows shown. */
export default function Kpis({ data }: { data: Page<Customer> }) {
  const rows = data.items;
  const people = rows.filter((c) => c.kind === 'PERSON').length;
  const newest = rows
    .map((c) => c.registeredAt)
    .sort()
    .at(-1)
    ?.slice(0, 10);
  return (
    <KpiStrip label="Customer summary">
      <Kpi
        label="Customers"
        value={data.total}
        note={rows.length < data.total ? `${rows.length} on this page` : 'all shown'}
      />
      <Kpi label="People and companies" wide>
        <SegmentBar
          segments={[
            { label: 'People', value: people, tone: 'info' },
            { label: 'Companies', value: rows.length - people, tone: 'accent' },
          ]}
        />
      </Kpi>
      {newest && <Kpi label="Latest registration" note={newest} />}
    </KpiStrip>
  );
}
