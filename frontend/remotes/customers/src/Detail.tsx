import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { hasRole, useUser } from '@erp/auth';
import { Icon } from '@erp/icons';
import { Badge, Facts, TableRegion, useScreenTitle } from '@erp/ui';
import { Link, useParams } from 'react-router';
import { ApiError, getCustomer, listApplications, type Application, type Customer } from './api';
import { STATUS_LABEL, TONE, displayName, formatDate, loadPrefix } from './format';

type View =
  | { kind: 'loading' }
  | { kind: 'missing' }
  | { kind: 'error' }
  | { kind: 'ok'; c: Customer; apps: Application[] };

function Message({ children, alert }: { children: React.ReactNode; alert?: boolean }) {
  return (
    <div className="customers-panel customers-message" role={alert ? 'alert' : undefined}>
      {children}
    </div>
  );
}

function DetailView({ id }: { id: string }) {
  const { user } = useUser();
  const canApply = hasRole(user, 'sales');
  const [view, setView] = useState<View>({ kind: 'loading' });

  const load = useCallback(() => {
    return Promise.all([getCustomer(id), listApplications(id)]).then(
      ([c, apps]) => setView({ kind: 'ok', c, apps: apps.items }),
      (e: unknown) =>
        setView(
          e instanceof ApiError && e.status === 404 ? { kind: 'missing' } : { kind: 'error' },
        ),
    );
  }, [id]);

  useEffect(() => {
    void load();
  }, [load]);

  const name = view.kind === 'ok' ? displayName(view.c) : null;
  const heading = name ?? (view.kind === 'missing' ? 'Customer not found' : 'Customer');
  const prefix = loadPrefix(view.kind !== 'loading', view.kind === 'error');
  const { titleRef } = useScreenTitle(`${prefix}${heading} · Customers`);
  // A changed heading is not announced by screen readers, so the status region says it.
  const announced = view.kind === 'loading' ? 'Loading customer…' : name ? `Customer ${name}` : '';

  return (
    <section className="customers-page">
      <div className="customers-bar">
        <h1 ref={titleRef} className="customers-title">
          {heading}
        </h1>
        <p className="visually-hidden" role="status">
          {announced}
        </p>
        {(view.kind === 'ok' || view.kind === 'missing') && (
          <Link className="customers-link" to="/customers">
            <Icon name="arrow-left" />
            Back to customers
          </Link>
        )}
      </div>
      {view.kind === 'missing' && (
        <Message>
          <p>No customer has this id.</p>
        </Message>
      )}
      {view.kind === 'error' && (
        <Message alert>
          <p>The customer could not be loaded.</p>
          <button
            className="customers-button"
            type="button"
            onClick={() => {
              setView({ kind: 'loading' });
              void load();
            }}
          >
            Retry
          </button>
        </Message>
      )}
      {view.kind === 'ok' && <Loaded c={view.c} apps={view.apps} canApply={canApply} />}
    </section>
  );
}

function Loaded({ c, apps, canApply }: { c: Customer; apps: Application[]; canApply: boolean }) {
  const facts: [string, ReactNode][] =
    c.kind === 'PERSON'
      ? [
          ['Email', c.email],
          ['Date of birth', c.dateOfBirth ?? ''],
        ]
      : [
          ['Email', c.email],
          ['Registration number', c.registrationNumber ?? ''],
        ];

  return (
    <>
      <div className="customers-panel">
        <Facts prefix="customers" items={facts} />
      </div>
      <div className="customers-bar">
        <h2 className="customers-subtitle">Applications</h2>
        {canApply && (
          <Link
            className="customers-button customers-button-primary"
            to={`/customers/${c.id}/apply`}
          >
            <Icon name="document" />
            New application
          </Link>
        )}
      </div>
      {apps.length === 0 ? (
        <Message>
          <p>No applications yet</p>
        </Message>
      ) : (
        <TableRegion prefix="customers" caption="Applications">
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
            {apps.map((a) => (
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
                <td>{formatDate(a.submittedAt)}</td>
                <td className="customers-num">{a.score}</td>
              </tr>
            ))}
          </tbody>
        </TableRegion>
      )}
    </>
  );
}

export default function Detail() {
  const { id = '' } = useParams();
  return <DetailView key={id} id={id} />;
}
