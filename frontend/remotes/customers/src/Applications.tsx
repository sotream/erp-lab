import { useEffect, useState } from 'react';
import { hasRole, useUser } from '@erp/auth';
import { Badge, TableRegion, useScreenTitle } from '@erp/ui';
import { Link } from 'react-router';
import { listAllApplications, type Application, type Page } from './api';
import { STATUS_LABEL, TONE, loadPrefix } from './format';

type Result = { status: string; data: Page<Application> | null };

function Body({
  data,
  failed,
  retry,
}: {
  data: Page<Application> | null;
  failed: boolean;
  retry: () => void;
}) {
  if (failed) {
    return (
      <div className="customers-panel customers-message" role="alert">
        <p>The applications could not be loaded.</p>
        <button className="customers-button" type="button" onClick={retry}>
          Retry
        </button>
      </div>
    );
  }
  if (data && data.items.length === 0) {
    return (
      <div className="customers-panel customers-message">
        <p>No applications match.</p>
      </div>
    );
  }
  return (
    <TableRegion prefix="customers" caption="Applications" busy={!data}>
      <thead>
        <tr>
          {['Status', 'Vehicle', 'Submitted', 'Score'].map((h) => (
            <th key={h} scope="col" className={h === 'Score' ? 'customers-num' : undefined}>
              {h}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {data
          ? data.items.map((a) => (
              <tr key={a.id}>
                <td>
                  <Link className="customers-link" to={`/customers/applications/${a.id}`}>
                    <Badge tone={TONE[a.status]} data-status={a.status}>
                      {STATUS_LABEL[a.status]}
                    </Badge>
                  </Link>
                </td>
                <td>
                  {a.vehicle.make} {a.vehicle.model}
                </td>
                <td>{a.submittedAt.slice(0, 10)}</td>
                <td className="customers-num">{a.score}</td>
              </tr>
            ))
          : [0, 1, 2, 3, 4].map((i) => (
              <tr key={i} aria-hidden="true">
                {[0, 1, 2, 3].map((j) => (
                  <td key={j}>
                    <span className="customers-skeleton" />
                  </td>
                ))}
              </tr>
            ))}
      </tbody>
    </TableRegion>
  );
}

export default function Applications() {
  const { status: auth, user } = useUser();
  const [picked, setPicked] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<(Result & { attempt: number }) | null>(null);
  const status = picked ?? (hasRole(user, 'credit-officer') ? 'IN_REVIEW' : '');
  const current = result?.status === status && result.attempt === attempt ? result : null;
  const data = current?.data ?? null;
  const failed = current !== null && data === null;
  const { titleRef } = useScreenTitle(
    `${loadPrefix(current !== null, failed)}Applications · Customers`,
  );

  useEffect(() => {
    if (auth === 'loading') return;
    let live = true;
    listAllApplications(status).then(
      (d) => live && setResult({ status, attempt, data: d }),
      () => live && setResult({ status, attempt, data: null }),
    );
    return () => {
      live = false;
    };
  }, [auth, status, attempt]);

  return (
    <section className="customers-page">
      <div className="customers-bar">
        <h1 ref={titleRef} className="customers-title">
          Applications
        </h1>
        <p className="visually-hidden" role="status">
          {current ? '' : 'Loading applications…'}
        </p>
        <label className="customers-filter">
          Status
          <select
            className="customers-control"
            value={status}
            onChange={(e) => setPicked(e.target.value)}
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
      <Body data={data} failed={failed} retry={() => setAttempt((a) => a + 1)} />
    </section>
  );
}
