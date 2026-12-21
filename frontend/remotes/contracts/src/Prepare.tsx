import { useEffect, useRef, useState, type FormEvent } from 'react';
import { hasRole, useUser } from '@erp/auth';
import { Icon } from '@erp/icons';
import { Facts, useScreenTitle } from '@erp/ui';
import { Link, useNavigate, useSearchParams } from 'react-router';
import {
  ApiError,
  getApplication,
  getCustomer,
  prepareContract,
  quote,
  type Application,
  type Quote,
} from './api';
import { formatRate } from './format';

const FIELDS = [
  { name: 'residualPercent', label: 'Residual percent', step: 0.01 },
  { name: 'kmPerYear', label: 'Km per year', step: 1 },
] as const;

type Values = Record<string, string>;
type Loaded = { a: Application; customer: string };
type Load =
  { kind: 'loading' } | { kind: 'missing' } | { kind: 'error' } | ({ kind: 'ok' } & Loaded);

const Back = () => (
  <Link className="contracts-link" to="/contracts">
    <Icon name="arrow-left" />
    Back to contracts
  </Link>
);

function Notice({ children, alert }: { children: React.ReactNode; alert?: boolean }) {
  return (
    <div className="contracts-panel contracts-message" role={alert ? 'alert' : undefined}>
      {children}
    </div>
  );
}

function explain(err: unknown): { found: Values; note: string } {
  const found: Values = {};
  const status = err instanceof ApiError ? err.status : 0;
  if (err instanceof ApiError && status === 422)
    for (const x of err.errors) found[x.field] = x.message;
  const known = FIELDS.some((f) => found[f.name]) || found.startDate;
  if (known) return { found, note: '' };
  if (status === 404) return { found, note: 'Application not found.' };
  if (status === 409)
    return { found, note: 'This application is not approved or already has a contract.' };
  return { found, note: 'The contract was not prepared. Your values are kept, try again.' };
}

function useLoad(enabled: boolean, applicationId: string, attempt: number) {
  const [load, setLoad] = useState<Load>({ kind: 'loading' });
  useEffect(() => {
    if (!enabled) return;
    let live = true;
    getApplication(applicationId)
      .then(async (a) => {
        const c = await getCustomer(a.customerId);
        const customer =
          c.kind === 'PERSON' ? `${c.firstName} ${c.lastName}` : (c.companyName ?? '');
        return { a, customer };
      })
      .then(
        (d) => live && setLoad({ kind: 'ok', ...d }),
        (e: unknown) =>
          live &&
          setLoad({ kind: e instanceof ApiError && e.status === 404 ? 'missing' : 'error' }),
      );
    return () => {
      live = false;
    };
  }, [enabled, applicationId, attempt]);
  return [load, setLoad] as const;
}

type Gate = 'loading' | 'forbidden' | 'missing' | 'error' | 'ok';

function gateOf(p: {
  waiting: boolean;
  allowed: boolean;
  applicationId: string;
  load: Load;
}): Gate {
  if (p.waiting || (p.allowed && p.load.kind === 'loading')) return 'loading';
  if (!p.allowed) return 'forbidden';
  if (!p.applicationId || p.load.kind === 'missing') return 'missing';
  return p.load.kind === 'error' ? 'error' : 'ok';
}

function Blocked({ gate, retry }: { gate: Gate; retry: () => void }) {
  if (gate === 'forbidden')
    return (
      <Notice alert>
        <p>You are not allowed to prepare contracts.</p>
      </Notice>
    );
  if (gate === 'missing')
    return (
      <Notice>
        <p>Application not found.</p>
      </Notice>
    );
  return (
    <Notice alert>
      <p>The application could not be loaded.</p>
      <button className="contracts-button" type="button" onClick={retry}>
        Retry
      </button>
    </Notice>
  );
}

// One frame for every state, so the h1 and the status region stay mounted while the content changes.
function Frame({
  titleRef,
  back,
  status,
  children,
}: {
  titleRef: (node: HTMLElement | null) => void;
  back: boolean;
  status: string;
  children: React.ReactNode;
}) {
  return (
    <section className="contracts-page">
      <div className="contracts-bar">
        <h1 ref={titleRef} className="contracts-title">
          Prepare contract
        </h1>
        {back && <Back />}
        <p className="visually-hidden" role="status">
          {status}
        </p>
      </div>
      {children}
    </section>
  );
}

export default function Prepare() {
  const applicationId = useSearchParams()[0].get('applicationId') ?? '';
  const navigate = useNavigate();
  const { status: auth, user } = useUser();
  const allowed = hasRole(user, 'sales');
  const [attempt, setAttempt] = useState(0);
  const [load, setLoad] = useLoad(allowed && !!applicationId, applicationId, attempt);
  const [values, setValues] = useState<Values>({});
  const [startDate, setStartDate] = useState('');
  const [errors, setErrors] = useState<Values>({});
  const [alert, setAlert] = useState('');
  const [sending, setSending] = useState(false);
  const [result, setResult] = useState<{ key: string; q: Quote | null } | null>(null);
  const form = useRef<HTMLFormElement>(null);
  const residual = (values.residualPercent ?? '').trim();
  const km = (values.kmPerYear ?? '').trim();
  const loaded = load.kind === 'ok' ? load.a : null;
  // The answer belongs to one set of inputs; after any change nothing is shown until the new answer arrives.
  const key = `${residual}|${km}|${startDate}`;
  const shown = result?.key === key ? result.q : null;

  // Live quote: 300 ms after the last change; the cleanup drops timers and stale answers.
  useEffect(() => {
    if (!loaded || !residual || !km) return;
    let live = true;
    const timer = setTimeout(() => {
      quote({
        listPrice: loaded.vehicle.listPrice,
        downPayment: loaded.downPayment,
        termMonths: loaded.termMonths,
        residualPercent: residual,
        kmPerYear: Number(km),
        ...(startDate ? { startDate } : {}),
      }).then(
        (q) => live && setResult({ key, q }),
        () => live && setResult({ key, q: null }),
      );
    }, 300);
    return () => {
      live = false;
      clearTimeout(timer);
    };
  }, [loaded, residual, km, startDate, key]);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (sending) return;
    setErrors({});
    setAlert('');
    setSending(true);
    try {
      const c = await prepareContract({
        applicationId,
        residualPercent: residual,
        kmPerYear: Number(km),
        ...(startDate ? { startDate } : {}),
      });
      navigate(`/contracts/${c.id}`);
    } catch (err) {
      const { found, note } = explain(err);
      setErrors(found);
      setAlert(note);
      const first = [...FIELDS.map((f) => f.name), 'startDate'].find((n) => found[n]);
      if (first) form.current?.querySelector<HTMLElement>(`[name="${first}"]`)?.focus();
      setSending(false);
    }
  }

  const gate = gateOf({ waiting: auth === 'loading', allowed, applicationId, load });
  const prefix = { loading: 'Loading: ', error: 'Error: ' }[gate as string] ?? '';
  const { titleRef } = useScreenTitle(`${prefix}Prepare contract · Contracts`);
  const retry = () => {
    setLoad({ kind: 'loading' });
    setAttempt((n) => n + 1);
  };

  if (gate !== 'ok' || load.kind !== 'ok')
    return (
      <Frame
        titleRef={titleRef}
        back={gate === 'forbidden' || gate === 'missing'}
        status={gate === 'loading' ? 'Loading…' : ''}
      >
        {gate !== 'loading' && <Blocked gate={gate} retry={retry} />}
      </Frame>
    );

  const { a, customer } = load;
  const v = a.vehicle;
  const status = sending
    ? 'Preparing contract…'
    : shown && `Quote ready, ${shown.monthlyPayment} a month, ${shown.schedule.length} payments`;
  return (
    <Frame titleRef={titleRef} back status={status || ''}>
      <div className="contracts-panel">
        <Facts
          prefix="contracts"
          items={[
            ['Customer', customer],
            ['Vehicle', `${v.make} ${v.model}`],
            ['VIN', v.vin],
            ['List price', v.listPrice],
            ['Term (months)', a.termMonths],
            ['Down payment', a.downPayment],
          ]}
        />
      </div>
      <form ref={form} className="contracts-panel contracts-form" noValidate onSubmit={submit}>
        {FIELDS.map((f) => (
          <div className="contracts-field" key={f.name}>
            <label htmlFor={`contracts-${f.name}`}>{f.label}</label>
            <input
              id={`contracts-${f.name}`}
              className="contracts-control"
              name={f.name}
              type="number"
              step={f.step}
              min={0}
              value={values[f.name] ?? ''}
              autoComplete="off"
              aria-invalid={errors[f.name] ? true : undefined}
              aria-describedby={errors[f.name] ? `contracts-${f.name}-error` : undefined}
              onChange={(e) => setValues({ ...values, [f.name]: e.target.value })}
            />
            <p className="contracts-error" id={`contracts-${f.name}-error`}>
              {errors[f.name]}
            </p>
          </div>
        ))}
        <div className="contracts-field">
          <label htmlFor="contracts-startDate">Start date</label>
          <input
            id="contracts-startDate"
            className="contracts-control"
            name="startDate"
            type="date"
            value={startDate}
            aria-invalid={errors.startDate ? true : undefined}
            aria-describedby={errors.startDate ? 'contracts-startDate-error' : undefined}
            onChange={(e) => setStartDate(e.target.value)}
          />
          <p className="contracts-error" id="contracts-startDate-error">
            {errors.startDate}
          </p>
        </div>
        {alert && (
          <p className="contracts-error contracts-error-box" role="alert">
            {alert}
          </p>
        )}
        <button
          className="contracts-button contracts-button-primary"
          type="submit"
          disabled={sending}
        >
          <Icon name="check" />
          Prepare contract
        </button>
      </form>
      {shown && (
        <>
          <h2 className="contracts-subtitle">Quote</h2>
          <div className="contracts-panel">
            <Facts
              prefix="contracts"
              items={[
                ['Monthly payment', shown.monthlyPayment],
                ['Residual value', shown.residualValue],
                ['Total payments', shown.totalPayments],
                ['Total interest', shown.totalInterest],
                ['Rate', formatRate(shown.annualRate)],
              ]}
            />
          </div>
        </>
      )}
    </Frame>
  );
}
