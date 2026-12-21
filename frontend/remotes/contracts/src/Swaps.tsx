import { TableRegion } from '@erp/ui';
import type { Swap } from './api';
import { formatKm } from './format';

const HEADS = ['Date', 'From', 'To', 'Odometer at swap', 'Handover km of new vehicle'];

export default function Swaps({ rows }: { rows: Swap[] }) {
  return (
    <TableRegion prefix="contracts" caption="Vehicle swaps">
      <thead>
        <tr>
          {HEADS.map((h, i) => (
            <th key={h} scope="col" className={i > 2 ? 'contracts-num' : undefined}>
              {h}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {rows.map((r) => (
          <tr key={r.swapId}>
            <td>{r.swapDate}</td>
            <td>{r.oldVehicle.vin}</td>
            <td>{r.newVehicle.vin}</td>
            <td className="contracts-num">{formatKm(r.odometerKm)}</td>
            <td className="contracts-num">{formatKm(r.newStartKm)}</td>
          </tr>
        ))}
      </tbody>
    </TableRegion>
  );
}
