import { useId, useRef, type ReactNode } from 'react';
import { useOverflow } from './useOverflow.ts';

// The scroll wrapper becomes a labelled, focusable region only while the table overflows it (design D5).
export function TableRegion({
  prefix,
  caption,
  busy,
  children,
}: {
  prefix: string;
  caption: string;
  busy?: boolean;
  children: ReactNode;
}) {
  const wrap = useRef<HTMLDivElement>(null);
  const overflow = useOverflow(wrap);
  const id = useId();
  return (
    <div
      ref={wrap}
      className={`${prefix}-table-wrap`}
      role={overflow ? 'region' : undefined}
      aria-labelledby={overflow ? id : undefined}
      tabIndex={overflow ? 0 : undefined}
    >
      <table className={`${prefix}-table`} aria-busy={busy}>
        <caption id={id} className="visually-hidden">
          {caption}
        </caption>
        {children}
      </table>
    </div>
  );
}
