import { useEffect, useRef, useState, type FormEvent } from 'react';
import { hasRole, useUser } from '@erp/auth';
import { useScreenTitle } from '@erp/ui';
import { Link, useNavigate, useParams } from 'react-router';
import { ApiError, listInStock, submitApplication, type Vehicle } from './api';
import { estimate, loadPrefix } from './format';

const FIELDS = [
  { name: 'termMonths', label: 'Term (months)' },
  { name: 'downPayment', label: 'Down payment' },
  { name: 'monthlyIncome', label: 'Monthly income' },
  { name: 'monthlyObligations', label: 'Monthly obligations' },
] as const;

type Values = Record<string, string>;
type Cars = { kind: 'loading' } | { kind: 'error' } | { kind: 'ok'; items: Vehicle[] };

function explain(err: unknown): { found: Values; alert: string } {
  const found: Values = {};
  if (err instanceof ApiError && err.status === 409)
    return { found, alert: 'This vehicle is no longer in stock' };
  if (err instanceof ApiError && err.status === 422)
    for (const x of err.errors) found[x.field] = x.message;
  const alert =
    Object.keys(found).length === 0
      ? 'The application was not submitted. Your values are kept, try again.'
      : '';
  return { found, alert };
}

const loadingText = (auth: boolean, loading: boolean) =>
  loading ? (auth ? 'Loading…' : 'Loading vehicles…') : '';

function Problem({
  denied,
  failed,
  retry,
}: {
  denied: boolean;
  failed: boolean;
  retry: () => void;
}) {
  if (denied)
    return (
      <div className="customers-panel customers-message" role="alert">
        <p>You are not allowed to submit applications.</p>
      </div>
    );
  if (!failed) return null;
  return (
    <div className="customers-panel customers-message" role="alert">
      <p>The vehicles could not be loaded.</p>
      <button className="customers-button" type="button" onClick={retry}>
        Retry
      </button>
    </div>
  );
}

export default function Apply() {
  const { id = '' } = useParams();
  const navigate = useNavigate();
  const { status: auth, user } = useUser();
  const allowed = hasRole(user, 'sales');
  const [cars, setCars] = useState<Cars>({ kind: 'loading' });
  const [attempt, setAttempt] = useState(0);
  const [vehicleId, setVehicleId] = useState('');
  const [values, setValues] = useState<Values>({});
  const [errors, setErrors] = useState<Values>({});
  const [alert, setAlert] = useState('');
  const [sending, setSending] = useState(false);
  const form = useRef<HTMLFormElement>(null);
  const loading = auth === 'loading' || (allowed && cars.kind === 'loading');
  const failedLoad = allowed && cars.kind === 'error';
  const { titleRef } = useScreenTitle(
    `${loadPrefix(!loading, failedLoad)}New application · Customers`,
  );

  useEffect(() => {
    if (!allowed) return;
    let live = true;
    listInStock().then(
      (p) => live && setCars({ kind: 'ok', items: p.items }),
      () => live && setCars({ kind: 'error' }),
    );
    return () => {
      live = false;
    };
  }, [allowed, attempt]);

  const car = cars.kind === 'ok' ? cars.items.find((v) => v.id === vehicleId) : undefined;
  const monthly = car
    ? estimate(car.listPrice, values.downPayment ?? '', values.termMonths ?? '')
    : null;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (sending) return;
    setErrors({});
    setAlert('');
    setSending(true);
    try {
      const a = await submitApplication({
        customerId: id,
        vehicleId,
        termMonths: Number((values.termMonths ?? '').trim()),
        downPayment: (values.downPayment ?? '').trim(),
        monthlyIncome: (values.monthlyIncome ?? '').trim(),
        monthlyObligations: (values.monthlyObligations ?? '').trim(),
      });
      navigate(`/customers/applications/${a.id}`);
    } catch (err) {
      const { found, alert: note } = explain(err);
      setErrors(found);
      setAlert(note);
      const first = ['vehicleId', ...FIELDS.map((f) => f.name)].find((n) => found[n]);
      if (first) form.current?.querySelector<HTMLElement>(`[name="${first}"]`)?.focus();
      setSending(false);
    }
  }

  const retry = () => {
    setCars({ kind: 'loading' });
    setAttempt((a) => a + 1);
  };
  const none = cars.kind === 'ok' && cars.items.length === 0;
  const items = cars.kind === 'ok' ? cars.items : [];
  const ready = allowed && cars.kind === 'ok';

  return (
    <section className="customers-page">
      <div className="customers-bar">
        <h1 ref={titleRef} className="customers-title">
          New application
        </h1>
        <p className="visually-hidden" role="status">
          {loadingText(auth === 'loading', loading)}
        </p>
        {!loading && (
          <Link className="customers-link" to={`/customers/${id}`}>
            Back to customer
          </Link>
        )}
      </div>
      <Problem denied={auth !== 'loading' && !allowed} failed={failedLoad} retry={retry} />
      {ready && (
        <form ref={form} className="customers-panel customers-form" noValidate onSubmit={submit}>
          {none && <p className="customers-message">No vehicle is available in stock.</p>}
          <div className="customers-field">
            <label htmlFor="customers-vehicleId">Vehicle</label>
            <select
              id="customers-vehicleId"
              className="customers-control"
              name="vehicleId"
              value={vehicleId}
              aria-invalid={errors.vehicleId ? true : undefined}
              aria-describedby={errors.vehicleId ? 'customers-vehicleId-error' : undefined}
              onChange={(e) => setVehicleId(e.target.value)}
            >
              <option value="">Select a vehicle</option>
              {items.map((v) => (
                <option key={v.id} value={v.id}>
                  {v.vin} · {v.make} {v.model} · {v.listPrice}
                </option>
              ))}
            </select>
            <p className="customers-error" id="customers-vehicleId-error">
              {errors.vehicleId}
            </p>
          </div>
          {FIELDS.map((f) => (
            <div className="customers-field" key={f.name}>
              <label htmlFor={`customers-${f.name}`}>{f.label}</label>
              <input
                id={`customers-${f.name}`}
                className="customers-control"
                name={f.name}
                type="number"
                step={f.name === 'termMonths' ? 1 : 0.01}
                min={0}
                value={values[f.name] ?? ''}
                autoComplete="off"
                aria-invalid={errors[f.name] ? true : undefined}
                aria-describedby={errors[f.name] ? `customers-${f.name}-error` : undefined}
                onChange={(e) => setValues({ ...values, [f.name]: e.target.value })}
              />
              <p className="customers-error" id={`customers-${f.name}-error`}>
                {errors[f.name]}
              </p>
            </div>
          ))}
          {monthly && (
            <p className="customers-estimate">
              Monthly estimate{' '}
              <output className="customers-estimate-value" aria-label="Monthly estimate">
                {monthly}
              </output>{' '}
              EUR
            </p>
          )}
          {alert && (
            <p className="customers-error customers-error-box" role="alert">
              {alert}
            </p>
          )}
          <button
            className="customers-button customers-button-primary"
            type="submit"
            disabled={sending || none}
          >
            Submit application
          </button>
        </form>
      )}
    </section>
  );
}
