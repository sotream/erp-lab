import { Kpi, KpiStrip, SegmentBar } from '@erp/ui';
import { STATUSES, type VehiclePage } from './api';
import { STATUS_LABEL, TONE, formatKm } from './format';

/** Figures from the page already on screen: no extra request. They describe the rows shown, not the whole fleet. */
const eur0 = new Intl.NumberFormat('en-IE', {
  style: 'currency',
  currency: 'EUR',
  maximumFractionDigits: 0,
});

export default function Kpis({ data }: { data: VehiclePage }) {
  const rows = data.items;
  const n = rows.length;
  const inService = rows.filter((v) => v.status === 'IN_SERVICE').length;
  // ponytail: Number() sums are exact enough for display; the backend owns the real money maths.
  const value = rows.reduce((s, v) => s + Number(v.listPrice), 0);
  const km = Math.round(rows.reduce((s, v) => s + v.mileageKm, 0) / n);
  return (
    <KpiStrip label="Fleet summary">
      <Kpi
        label="Vehicles"
        value={data.total}
        note={`${eur0.format(value)} list value${n < data.total ? `, ${n} on this page` : ''}`}
        {...(inService > 0 && {
          chip: { text: `${inService} in service`, tone: 'warning' as const },
        })}
      />
      <Kpi label="Status on this page" wide>
        <SegmentBar
          segments={STATUSES.map((s) => ({
            label: STATUS_LABEL[s],
            value: rows.filter((v) => v.status === s).length,
            tone: TONE[s],
          }))}
        />
      </Kpi>
      <Kpi
        label="Average mileage"
        value={km}
        format={formatKm}
        spark={rows.map((v) => v.mileageKm)}
      />
    </KpiStrip>
  );
}
