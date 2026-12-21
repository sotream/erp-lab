import type { ReactNode } from 'react';

export function Facts({ prefix, items }: { prefix: string; items: [string, ReactNode][] }) {
  return (
    <dl className={`${prefix}-facts`}>
      {items.map(([k, v]) => (
        <div key={k}>
          <dt>{k}</dt>
          <dd>{v}</dd>
        </div>
      ))}
    </dl>
  );
}
