import { useEffect, useId, useState, type ReactNode } from 'react';
import { hasRole, useUser } from '@erp/auth';
import { Icon } from '@erp/icons';
import { Badge, EmptyArt, TableRegion, useScreenTitle } from '@erp/ui';
import { Link, useSearchParams } from 'react-router';
import { PAGE_SIZE, listCustomers, type Customer, type Page } from './api';
import { displayName, loadPrefix } from './format';
import Kpis from './Kpis';

type Result = { key: string; data: Page<Customer> | null };

const HEADS = ['Name', 'Kind', 'Email', 'Registration number'];

function Message({ children, alert }: { children: ReactNode; alert?: boolean }) {
  return (
    <div className="customers-panel customers-message" role={alert ? 'alert' : undefined}>
      {!alert && <EmptyArt />}
      {children}
    </div>
  );
}

function Rows({ data }: { data: Page<Customer> | null }) {
  if (!data) {
    return [0, 1, 2, 3, 4].map((i) => (
      <tr key={i} aria-hidden="true">
        {HEADS.map((h) => (
          <td key={h}>
            <span className="customers-skeleton" />
          </td>
        ))}
      </tr>
    ));
  }
  return data.items.map((c) => (
    <tr key={c.id}>
      <td>
        <Link className="customers-link" to={`/customers/${c.id}`}>
          {displayName(c)}
        </Link>
      </td>
      <td>
        <Badge tone={c.kind === 'PERSON' ? 'neutral' : 'accent'}>
          {c.kind === 'PERSON' ? 'Person' : 'Company'}
        </Badge>
      </td>
      <td>{c.email}</td>
      <td>{c.registrationNumber ?? ''}</td>
    </tr>
  ));
}

function Pager({ page, total, go }: { page: number; total: number; go: (page: number) => void }) {
  const last = Math.max(0, Math.ceil(total / PAGE_SIZE) - 1);
  return (
    <nav className="customers-pager" aria-label="Pages">
      <button
        className="customers-button"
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
        className="customers-button"
        type="button"
        disabled={page >= last}
        onClick={() => go(page + 1)}
      >
        Next
      </button>
    </nav>
  );
}

const REGISTER = (
  <Link className="customers-button customers-button-primary" to="/customers/new">
    <Icon name="plus" />
    Register customer
  </Link>
);

function Body({
  data,
  failed,
  q,
  page,
  canWrite,
  retry,
  go,
}: {
  data: Page<Customer> | null;
  failed: boolean;
  q: string;
  page: number;
  canWrite: boolean;
  retry: () => void;
  go: (page: number) => void;
}) {
  if (failed) {
    return (
      <Message alert>
        <p>The customers could not be loaded.</p>
        <button className="customers-button" type="button" onClick={retry}>
          Retry
        </button>
      </Message>
    );
  }
  if (data && data.items.length === 0) {
    return (
      <Message>
        <p>{q ? 'No customers match.' : 'No customers yet'}</p>
        {canWrite && !q && REGISTER}
      </Message>
    );
  }
  return (
    <>
      {data && <Kpis data={data} />}
      <TableRegion prefix="customers" caption="Customers" busy={!data}>
        <thead>
          <tr>
            {HEADS.map((h) => (
              <th key={h} scope="col">
                {h}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          <Rows data={data} />
        </tbody>
      </TableRegion>
      {data && data.total > PAGE_SIZE && <Pager page={page} total={data.total} go={go} />}
    </>
  );
}

// Loading, then the count once the request settled and nothing changed for 500 ms.
function useStatusMessage(key: string, current: Result | null) {
  const [counted, setCounted] = useState<{ key: string; text: string } | null>(null);
  const total = current?.data?.total;
  useEffect(() => {
    if (total === undefined) return;
    const t = setTimeout(
      () => setCounted({ key, text: `${total} ${total === 1 ? 'customer' : 'customers'}` }),
      500,
    );
    return () => clearTimeout(t);
  }, [key, total]);
  if (!current) return 'Loading customers…';
  if (!current.data) return '';
  return counted?.key === key ? counted.text : '';
}

export default function List() {
  const { user } = useUser();
  const canWrite = hasRole(user, 'sales');
  // the shell's header search arrives as ?q=
  const [params] = useSearchParams();
  const fromUrl = params.get('q') ?? '';
  const [input, setInput] = useState(fromUrl);
  const [seenUrl, setSeenUrl] = useState(fromUrl);
  if (seenUrl !== fromUrl) {
    setSeenUrl(fromUrl);
    setInput(fromUrl);
  }
  const [page, setPage] = useState(0);
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<Result | null>(null);
  // The result belongs to one request; anything else on screen is loading.
  // ponytail: no debounce, the Search test checks the filtered rows right after the change; stale answers are dropped.
  const q = input.trim();
  const key = `${q}|${page}|${attempt}`;
  const current = result?.key === key ? result : null;
  const data = current?.data ?? null;
  const failed = current !== null && data === null;
  const { titleRef } = useScreenTitle(
    `${loadPrefix(current !== null, failed)}Customers · Customers`,
  );
  const message = useStatusMessage(key, current);
  const searchId = useId();

  useEffect(() => {
    let live = true;
    listCustomers(q, page).then(
      (d) => live && setResult({ key, data: d }),
      () => live && setResult({ key, data: null }),
    );
    return () => {
      live = false;
    };
  }, [q, page, key]);

  return (
    <section className="customers-page">
      <div className="customers-bar">
        <h1 ref={titleRef} className="customers-title">
          Customers
        </h1>
        <p className="visually-hidden" role="status">
          {message}
        </p>
        <div className="customers-bar-tools">
          <label className="visually-hidden" htmlFor={searchId}>
            Search customers
          </label>
          <span className="customers-search">
            <Icon name="search" />
            <input
              id={searchId}
              className="customers-control"
              type="search"
              autoComplete="off"
              value={input}
              onChange={(e) => {
                setInput(e.target.value);
                setPage(0);
              }}
            />
          </span>
          {canWrite && !(data?.total === 0 && !q) && REGISTER}
        </div>
      </div>
      <Body
        data={data}
        failed={failed}
        q={q}
        page={page}
        canWrite={canWrite}
        retry={() => setAttempt((a) => a + 1)}
        go={setPage}
      />
    </section>
  );
}
