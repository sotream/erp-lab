import { useEffect, useState, type ReactNode } from 'react';
import { Icon } from '@erp/icons';
import { Badge, EmptyArt, TableRegion, useScreenTitle } from '@erp/ui';
import { Link } from 'react-router';
import { PAGE_SIZE, listContracts, type Contract, type Page } from './api';
import { STATUS_LABEL, TONE } from './format';
import Kpis from './Kpis';

type Result = { key: string; data: Page<Contract> | null };

const HEADS = ['Customer', 'Vehicle', 'Monthly payment', 'Status'];

function Message({ children, alert }: { children: ReactNode; alert?: boolean }) {
  return (
    <div className="contracts-panel contracts-message" role={alert ? 'alert' : undefined}>
      {!alert && <EmptyArt />}
      {children}
    </div>
  );
}

function Rows({ data }: { data: Page<Contract> | null }) {
  if (!data) {
    return [0, 1, 2, 3, 4].map((i) => (
      <tr key={i} aria-hidden="true">
        {HEADS.map((h) => (
          <td key={h}>
            <span className="contracts-skeleton" />
          </td>
        ))}
      </tr>
    ));
  }
  return data.items.map((c) => (
    <tr key={c.id}>
      <td>
        <Link className="contracts-link" to={`/contracts/${c.id}`}>
          {c.customerName}
        </Link>
      </td>
      <td>
        {c.vehicle.make} {c.vehicle.model}
      </td>
      <td className="contracts-num">{c.monthlyPayment}</td>
      <td>
        <Badge tone={TONE[c.status]} data-status={c.status}>
          {STATUS_LABEL[c.status]}
        </Badge>
      </td>
    </tr>
  ));
}

function titlePrefix(failed: boolean, data: Page<Contract> | null) {
  if (failed) return 'Error: ';
  return data ? '' : 'Loading: ';
}

function Pager({ page, total, go }: { page: number; total: number; go: (page: number) => void }) {
  const last = Math.max(0, Math.ceil(total / PAGE_SIZE) - 1);
  return (
    <nav className="contracts-pager" aria-label="Pages">
      <button
        className="contracts-button"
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
        className="contracts-button"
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
    listContracts(status, page).then(
      (d) => live && setResult({ key, data: d }),
      () => live && setResult({ key, data: null }),
    );
    return () => {
      live = false;
    };
  }, [status, page, key]);

  const { titleRef } = useScreenTitle(`${titlePrefix(failed, data)}Contracts · Contracts`);

  let body: ReactNode;
  if (failed) {
    body = (
      <Message alert>
        <p>The contracts could not be loaded.</p>
        <button className="contracts-button" type="button" onClick={() => setAttempt((a) => a + 1)}>
          Retry
        </button>
      </Message>
    );
  } else if (data && data.items.length === 0) {
    body = (
      <Message>
        <p>{status ? 'No contracts match.' : 'No contracts yet'}</p>
      </Message>
    );
  } else {
    body = (
      <>
        {!data && (
          <p className="visually-hidden" role="status">
            Loading contracts…
          </p>
        )}
        {data && <Kpis data={data} />}
        <TableRegion prefix="contracts" caption="Contracts" busy={!data}>
          <thead>
            <tr>
              {HEADS.map((h) => (
                <th
                  key={h}
                  scope="col"
                  className={h === 'Monthly payment' ? 'contracts-num' : undefined}
                >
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
    <section className="contracts-page">
      <div className="contracts-bar">
        <h1 ref={titleRef} className="contracts-title">
          Contracts
        </h1>
        <div className="contracts-bar-tools">
          <label className="contracts-filter">
            Status
            <select
              className="contracts-control"
              value={status}
              onChange={(e) => {
                setStatus(e.target.value);
                setPage(0);
              }}
            >
              <option value="">All</option>
              <option value="DRAFT">Draft</option>
              <option value="SIGNING">Signing</option>
              <option value="SIGNED">Signed</option>
              <option value="BUYING_OUT">Buying out</option>
              <option value="RETURNING">Returning</option>
              <option value="CLOSED">Closed</option>
              <option value="CANCELLED">Cancelled</option>
            </select>
          </label>
          <Link className="contracts-button" to="/contracts/calculator">
            <Icon name="calculator" />
            Calculator
          </Link>
        </div>
      </div>
      {body}
    </section>
  );
}
