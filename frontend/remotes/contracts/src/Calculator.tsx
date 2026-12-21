import { useRef, useState, type FormEvent } from 'react';
import { Icon } from '@erp/icons';
import { Facts, useScreenTitle } from '@erp/ui';
import { Link } from 'react-router';
import { ApiError, quote, type Quote } from './api';
import { formatRate } from './format';
import Schedule from './Schedule';

const FIELDS = [
  { name: 'listPrice', label: 'List price', step: 0.01 },
  { name: 'downPayment', label: 'Down payment', step: 0.01 },
  { name: 'termMonths', label: 'Term (months)', step: 1 },
  { name: 'residualPercent', label: 'Residual percent', step: 0.01 },
  { name: 'kmPerYear', label: 'Km per year', step: 1 },
] as const;

type Values = Record<string, string>;

function fieldErrors(err: unknown): Values {
  const found: Values = {};
  if (err instanceof ApiError && err.status === 422)
    for (const x of err.errors) found[x.field] = x.message;
  return found;
}

export default function Calculator() {
  const [values, setValues] = useState<Values>({});
  const [startDate, setStartDate] = useState('');
  const [errors, setErrors] = useState<Values>({});
  const [alert, setAlert] = useState('');
  const [sending, setSending] = useState(false);
  const [result, setResult] = useState<Quote | null>(null);
  const form = useRef<HTMLFormElement>(null);
  const { titleRef } = useScreenTitle('Calculator · Contracts');
  const v = (n: string) => (values[n] ?? '').trim();

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (sending) return;
    setErrors({});
    setAlert('');
    setSending(true);
    try {
      setResult(
        await quote({
          listPrice: v('listPrice'),
          downPayment: v('downPayment'),
          termMonths: Number(v('termMonths')),
          residualPercent: v('residualPercent'),
          kmPerYear: Number(v('kmPerYear')),
          ...(startDate ? { startDate } : {}),
        }),
      );
    } catch (err) {
      const found = fieldErrors(err);
      setResult(null);
      setErrors(found);
      const first = [...FIELDS.map((f) => f.name), 'startDate'].find((n) => found[n]);
      if (first) form.current?.querySelector<HTMLElement>(`[name="${first}"]`)?.focus();
      else setAlert('The quote could not be calculated. Your values are kept, try again.');
    }
    setSending(false);
  }

  return (
    <section className="contracts-page">
      <div className="contracts-bar">
        <h1 ref={titleRef} className="contracts-title">
          Calculator
        </h1>
        <Link className="contracts-link" to="/contracts">
          <Icon name="arrow-left" />
          Back to contracts
        </Link>
        <p className="visually-hidden" role="status">
          {sending
            ? 'Calculating…'
            : result &&
              `Quote ready, ${result.monthlyPayment} a month, ${result.schedule.length} payments`}
        </p>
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
          <Icon name="calculator" />
          Calculate
        </button>
      </form>
      {result && (
        <>
          <h2 className="contracts-subtitle">Result</h2>
          <div className="contracts-panel">
            <Facts
              prefix="contracts"
              items={[
                ['Monthly payment', result.monthlyPayment],
                ['Residual value', result.residualValue],
                ['Total payments', result.totalPayments],
                ['Total interest', result.totalInterest],
                ['Rate', formatRate(result.annualRate)],
              ]}
            />
          </div>
          <Schedule rows={result.schedule} />
        </>
      )}
    </section>
  );
}
