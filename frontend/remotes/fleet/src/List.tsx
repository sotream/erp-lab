import { useEffect, useState, type ReactNode } from 'react';
import { hasRole, useUser } from '@erp/auth';
import { Icon } from '@erp/icons';
import { Badge, EmptyArt, TableRegion, useScreenTitle } from '@erp/ui';
import { Link, useSearchParams } from 'react-router';
import { listCache } from './list-cache';
import { useReducedMotion } from './motion';
import { PAGE_SIZE, STATUSES, listVehicles, type Status, type VehiclePage } from './api';
import { STATUS_LABEL, TONE, formatKm, formatPrice } from './format';
import Kpis from './Kpis';

type Result = { key: string; data: VehiclePage | null };

const HEADS = ['VIN', 'Vehicle', 'Year', 'Mileage', 'List price', 'Status'];
const NUMERIC = new Set(['Mileage', 'List price']);

function Message({ children, alert }: { children: ReactNode; alert?: boolean }) {
  return (
    <div className="fleet-panel fleet-message" role={alert ? 'alert' : undefined}>
      {!alert && <EmptyArt />}
      {children}
    </div>
  );
}

function Rows({ data, motion }: { data: VehiclePage | null; motion: boolean }) {
  if (!data) {
    return [0, 1, 2, 3, 4].map((i) => (
      <tr key={i} aria-hidden="true">
        {HEADS.map((h) => (
          <td key={h}>
            <span className="fleet-skeleton" />
          </td>
        ))}
      </tr>
    ));
  }
  return data.items.map((v) => (
    <tr key={v.id} style={{ viewTransitionName: `vehicle-${v.id}` }}>
      <td>
        <Link
          className="fleet-link"
          to={`/fleet/${v.id}`}
          state={{ vehicle: v }}
          viewTransition={motion}
        >
          {v.vin}
        </Link>
      </td>
      <td>
        {v.make} {v.model}
      </td>
      <td>{v.year}</td>
      <td className="fleet-num">{formatKm(v.mileageKm)}</td>
      <td className="fleet-num">{formatPrice(v.listPrice)}</td>
      <td>
        <Badge tone={TONE[v.status]} data-status={v.status}>
          {STATUS_LABEL[v.status]}
        </Badge>
      </td>
    </tr>
  ));
}

function Table({ data, motion }: { data: VehiclePage | null; motion: boolean }) {
  return (
    <TableRegion prefix="fleet" caption="Vehicles" busy={!data}>
      <thead>
        <tr>
          {HEADS.map((h) => (
            <th key={h} scope="col" className={NUMERIC.has(h) ? 'fleet-num' : undefined}>
              {h}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        <Rows data={data} motion={motion} />
      </tbody>
    </TableRegion>
  );
}

function Pager({ page, total, go }: { page: number; total: number; go: (page: number) => void }) {
  const last = Math.max(0, Math.ceil(total / PAGE_SIZE) - 1);
  return (
    <nav className="fleet-pager" aria-label="Pages">
      <button
        className="fleet-button"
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
        className="fleet-button"
        type="button"
        disabled={page >= last}
        onClick={() => go(page + 1)}
      >
        Next
      </button>
    </nav>
  );
}

function Body({
  data,
  failed,
  status,
  page,
  retry,
  go,
  canWrite,
  motion,
}: {
  data: VehiclePage | null;
  failed: boolean;
  status: Status | null;
  page: number;
  retry: () => void;
  go: (next: { status?: Status | null; page?: number }) => void;
  canWrite: boolean;
  motion: boolean;
}) {
  if (failed) {
    return (
      <Message alert>
        <p>The vehicles could not be loaded.</p>
        <button className="fleet-button" type="button" onClick={retry}>
          Retry
        </button>
      </Message>
    );
  }
  if (data && data.total === 0 && !status) {
    return (
      <Message>
        <p>No vehicles yet</p>
        {canWrite && (
          <Link className="fleet-button fleet-button-primary" to="/fleet/new">
            Register a vehicle
          </Link>
        )}
      </Message>
    );
  }
  if (data && data.items.length === 0) {
    return (
      <Message>
        <p>No vehicles match.</p>
        {page > 0 ? (
          <Link className="fleet-button" to={status ? `/fleet?status=${status}` : '/fleet'}>
            First page
          </Link>
        ) : (
          <button className="fleet-button" type="button" onClick={() => go({ status: null })}>
            Clear filter
          </button>
        )}
      </Message>
    );
  }
  return (
    <>
      {data && <Kpis data={data} />}
      <Table data={data} motion={motion} />
      {data && data.total > PAGE_SIZE && (
        <Pager page={page} total={data.total} go={(p) => go({ page: p })} />
      )}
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
      () => setCounted({ key, text: `${total} ${total === 1 ? 'vehicle' : 'vehicles'}` }),
      500,
    );
    return () => clearTimeout(t);
  }, [key, total]);
  if (!current) return 'Loading vehicles…';
  return counted?.key === key ? counted.text : '';
}

export default function List() {
  const { user } = useUser();
  const canWrite = hasRole(user, 'fleet-manager');
  const [params, setParams] = useSearchParams();
  const status = STATUSES.find((s) => s === params.get('status')) ?? null;
  const n = Number(params.get('page'));
  const page = Number.isInteger(n) && n > 0 ? n : 0;
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<Result | null>(null);
  // The result belongs to one request; anything else on screen is loading.
  const key = `${status}|${page}|${attempt}`;
  const current = result?.key === key ? result : null;
  const motion = !useReducedMotion();

  useEffect(() => {
    let live = true;
    listVehicles(status, page).then(
      (data) => {
        if (!live) return;
        listCache.set(`${status}|${page}`, data);
        setResult({ key, data });
      },
      () => live && setResult({ key, data: null }),
    );
    return () => {
      live = false;
    };
  }, [status, page, key]);

  const go = (next: { status?: Status | null; page?: number }) => {
    const q = new URLSearchParams();
    const s = next.status === undefined ? status : next.status;
    if (s) q.set('status', s);
    if (next.page) q.set('page', String(next.page));
    setParams(q);
  };

  const registerEmpty = current?.data?.total === 0 && !status;
  const failed = current !== null && current.data === null;
  const { titleRef } = useScreenTitle(
    `${current ? (failed ? 'Error: ' : '') : 'Loading: '}Vehicles · Fleet`,
  );

  const message = useStatusMessage(key, current);

  return (
    <section className="fleet-page">
      <div className="fleet-bar">
        <h1 ref={titleRef} className="fleet-title">
          Vehicles
        </h1>
        <p className="visually-hidden" role="status">
          {message}
        </p>
        <div className="fleet-bar-tools">
          <label className="fleet-filter">
            <span>Status</span>
            <select
              className="fleet-control"
              value={status ?? ''}
              onChange={(e) => go({ status: (e.target.value as Status) || null, page: 0 })}
            >
              <option value="">All statuses</option>
              {STATUSES.map((s) => (
                <option key={s} value={s}>
                  {STATUS_LABEL[s]}
                </option>
              ))}
            </select>
          </label>
          {canWrite && !registerEmpty && (
            <Link className="fleet-button fleet-button-primary" to="/fleet/new">
              <Icon name="plus" />
              Add vehicle
            </Link>
          )}
        </div>
      </div>
      <Body
        data={current ? current.data : (listCache.get(`${status}|${page}`) ?? null)}
        failed={failed}
        status={status}
        page={page}
        retry={() => setAttempt((a) => a + 1)}
        go={go}
        canWrite={canWrite}
        motion={motion}
      />
    </section>
  );
}
