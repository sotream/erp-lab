import { useRef, useState, type FormEvent } from 'react';
import { useScreenTitle } from '@erp/ui';
import { useNavigate } from 'react-router';
import { ApiError, registerCustomer, type NewCustomer } from './api';

type Kind = NewCustomer['kind'];

const FIELDS = {
  PERSON: [
    { name: 'firstName', label: 'First name' },
    { name: 'lastName', label: 'Last name' },
    { name: 'dateOfBirth', label: 'Date of birth', type: 'date' },
    { name: 'email', label: 'Email', type: 'email' },
  ],
  COMPANY: [
    { name: 'companyName', label: 'Company name' },
    { name: 'registrationNumber', label: 'Registration number' },
    { name: 'email', label: 'Email', type: 'email' },
  ],
} as const;

type Values = Record<string, string>;

function fieldErrors(err: unknown, names: string[]) {
  const found: Values = {};
  if (err instanceof ApiError && err.status === 422) {
    for (const x of err.errors) if (names.includes(x.field)) found[x.field] = x.message;
  }
  return found;
}

export default function Register() {
  const navigate = useNavigate();
  const { titleRef } = useScreenTitle('Register customer · Customers');
  const [kind, setKind] = useState<Kind>('PERSON');
  const [values, setValues] = useState<Values>({});
  const [errors, setErrors] = useState<Values>({});
  const [failed, setFailed] = useState(false);
  const [sending, setSending] = useState(false);
  const form = useRef<HTMLFormElement>(null);
  const fields = FIELDS[kind];

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (sending) return;
    setErrors({});
    setFailed(false);
    setSending(true);
    const body = { kind } as Record<string, string>;
    for (const f of fields) body[f.name] = (values[f.name] ?? '').trim();
    try {
      const c = await registerCustomer(body as NewCustomer);
      navigate(`/customers/${c.id}`);
    } catch (err) {
      const found = fieldErrors(
        err,
        fields.map((f) => f.name),
      );
      setErrors(found);
      setFailed(Object.keys(found).length === 0);
      const first = fields.find((f) => found[f.name]);
      if (first) form.current?.querySelector<HTMLInputElement>(`[name="${first.name}"]`)?.focus();
      setSending(false);
    }
  }

  return (
    <section className="customers-page">
      <h1 ref={titleRef} className="customers-title">
        Register customer
      </h1>
      <form ref={form} className="customers-panel customers-form" noValidate onSubmit={submit}>
        <fieldset className="customers-kind">
          <legend>Kind</legend>
          {(['PERSON', 'COMPANY'] as const).map((k) => (
            <label key={k}>
              <input
                type="radio"
                name="kind"
                checked={kind === k}
                onChange={() => {
                  setKind(k);
                  setErrors({});
                }}
              />
              {k === 'PERSON' ? 'Person' : 'Company'}
            </label>
          ))}
        </fieldset>
        {fields.map((f) => (
          <div className="customers-field" key={f.name}>
            <label htmlFor={`customers-${f.name}`}>{f.label}</label>
            <input
              id={`customers-${f.name}`}
              className="customers-control"
              name={f.name}
              type={'type' in f ? f.type : 'text'}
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
        {failed && (
          <p className="customers-error customers-error-box" role="alert">
            The customer was not registered. Your values are kept, try again.
          </p>
        )}
        <button
          className="customers-button customers-button-primary"
          type="submit"
          disabled={sending}
        >
          Register
        </button>
      </form>
    </section>
  );
}
