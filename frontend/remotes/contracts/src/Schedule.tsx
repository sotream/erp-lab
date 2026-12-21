import { TableRegion } from '@erp/ui';
import type { Row } from './api';

const HEADS = ['Due date', 'Payment', 'Interest', 'Principal', 'Balance'];

export default function Schedule({ rows }: { rows: Row[] }) {
  return (
    <TableRegion prefix="contracts" caption="Schedule">
      <thead>
        <tr>
          {HEADS.map((h, i) => (
            <th key={h} scope="col" className={i ? 'contracts-num' : undefined}>
              {h}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {rows.map((r) => (
          <tr key={r.number}>
            <td>{r.dueDate}</td>
            <td className="contracts-num">{r.payment}</td>
            <td className="contracts-num">{r.interest}</td>
            <td className="contracts-num">{r.principal}</td>
            <td className="contracts-num">{r.balance}</td>
          </tr>
        ))}
      </tbody>
    </TableRegion>
  );
}
