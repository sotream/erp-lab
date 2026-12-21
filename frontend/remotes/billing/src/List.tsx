import { useEffect, useState, type ReactNode } from 'react';
import { Badge, EmptyArt, TableRegion, useScreenTitle } from '@erp/ui';
import { Link } from 'react-router';
import { PAGE_SIZE, listInvoices, type Invoice, type Page } from './api';
import { STATUS_LABEL, TONE } from './format';
import Kpis from './Kpis';

type Result = { key: string; data: Page<Invoice> | null };

const HEADS = ['Customer', 'Installment', 'Due date', 'Amount', 'Outstanding', 'Status'];
const NUMERIC = ['Amount', 'Outstanding'];

function Message({ children, alert }: { children: ReactNode; alert?: boolean }) {
  return (
    <div className="billing-panel billing-message" role={alert ? 'alert' : undefined}>
      {!alert && <EmptyArt />}
      {children}
    </div>
  );
}

function Rows({ data }: { data: Page<Invoice> | null }) {
  if (!data) {
    return [0, 1, 2, 3, 4].map((i) => (
      <tr key={i} aria-hidden="true">
        {HEADS.map((h) => (
          <td key={h}>
            <span className="billing-skeleton" />
          </td>
        ))}
      </tr>
    ));
  }
  return data.items.map((i) => (
    <tr key={i.id}>
      <td>
        <Link className="billing-link" to={`/billing/invoices/${i.id}`}>
          {i.customerName}
        </Link>
      </td>
      <td>
        {i.kind === 'FINAL' ? (
          <Badge tone="accent">Final</Badge>
        ) : i.kind === 'SWAP' ? (
          <Badge tone="accent">Swap</Badge>
        ) : i.kind === 'BUYOUT' ? (
          <Badge tone="accent">Buyout</Badge>
        ) : (
          `${i.installment} of ${i.installments}`
        )}
      </td>
      <td>{i.dueDate}</td>
      <td className="billing-num">{i.amount}</td>
      <td className="billing-num">{i.outstanding}</td>
      <td>
        <Badge tone={TONE[i.status]} data-status={i.status}>
          {STATUS_LABEL[i.status]}
        </Badge>
      </td>
    </tr>
  ));
}

function titlePrefix(failed: boolean, data: Page<Invoice> | null) {
  if (failed) return 'Error: ';
  return data ? '' : 'Loading: ';
}

function Pager({ page, total, go }: { page: number; total: number; go: (page: number) => void }) {
  const last = Math.max(0, Math.ceil(total / PAGE_SIZE) - 1);
  return (
    <nav className="billing-pager" aria-label="Pages">
      <button
        className="billing-button"
        type="button"
        disabled={page === 0}
        onClick={() => go(page - 1)}
      >
        Previous
      </button>
      <span>
        Page {page + 1} of {last + 1}
      </span>
      <button
        className="billing-button"
        type="button"
        disabled={page >= last}
        onClick={() => go(page + 1)}
      >
        Next
      </button>
    </nav>
  );
}

export default function List() {
  const [status, setStatus] = useState('');
  const [page, setPage] = useState(0);
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<Result | null>(null);
  // The result belongs to one request; anything else on screen is loading.
  const key = `${status}|${page}|${attempt}`;
  const current = result?.key === key ? result : null;
  const data = current?.data ?? null;
  const failed = current !== null && data === null;

  useEffect(() => {
    let live = true;
    listInvoices(status, page).then(
      (d) => {
        if (!live) return;
        // a page past the end (rows were removed meanwhile): step back instead of showing an empty list
        if (d.items.length === 0 && page > 0)
          setPage(Math.max(0, Math.min(page - 1, Math.ceil(d.total / PAGE_SIZE) - 1)));
        else setResult({ key, data: d });
      },
      () => live && setResult({ key, data: null }),
    );
    return () => {
      live = false;
    };
  }, [status, page, key]);

  const { titleRef } = useScreenTitle(`${titlePrefix(failed, data)}Invoices · Billing`);

  let body: ReactNode;
  if (failed) {
    body = (
      <Message alert>
        <p>The invoices could not be loaded.</p>
        <button className="billing-button" type="button" onClick={() => setAttempt((a) => a + 1)}>
          Retry
        </button>
      </Message>
    );
  } else if (data && data.items.length === 0) {
    body = (
      <Message>
        <p>{status ? 'No invoices match.' : 'No invoices yet'}</p>
      </Message>
    );
  } else {
    body = (
      <>
        {!data && (
          <p className="visually-hidden" role="status">
            Loading invoices…
          </p>
        )}
        {data && <Kpis data={data} />}
        <TableRegion prefix="billing" caption="Invoices" busy={!data}>
          <thead>
            <tr>
              {HEADS.map((h) => (
                <th key={h} scope="col" className={NUMERIC.includes(h) ? 'billing-num' : undefined}>
                  {h}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            <Rows data={data} />
          </tbody>
        </TableRegion>
        {data && data.total > PAGE_SIZE && <Pager page={page} total={data.total} go={setPage} />}
      </>
    );
  }

  return (
    <section className="billing-page">
      <div className="billing-bar">
        <h1 ref={titleRef} className="billing-title">
          Invoices
        </h1>
        <label className="billing-filter">
          Status
          <select
            className="billing-control"
            value={status}
            onChange={(e) => {
              setStatus(e.target.value);
              setPage(0);
            }}
          >
            <option value="">All</option>
            {Object.entries(STATUS_LABEL).map(([v, l]) => (
              <option key={v} value={v}>
                {l}
              </option>
            ))}
          </select>
        </label>
      </div>
      {body}
    </section>
  );
}
