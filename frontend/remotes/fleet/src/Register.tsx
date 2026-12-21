import { hasRole, useUser } from '@erp/auth';
import { useRef, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { useScreenTitle } from '@erp/ui';
import { ApiError, FORBIDDEN, registerVehicle } from './api';
import {
  makeRule,
  mileageRule,
  modelRule,
  normaliseVin,
  priceRule,
  vinRule,
  yearRule,
} from './vehicle-rules';

const FIELDS = [
  { name: 'vin', label: 'VIN', rule: vinRule, autoComplete: 'off' },
  { name: 'make', label: 'Make', rule: makeRule, autoComplete: 'off' },
  { name: 'model', label: 'Model', rule: modelRule, autoComplete: 'off' },
  { name: 'year', label: 'Year', rule: yearRule, autoComplete: 'off', inputMode: 'numeric' },
  {
    name: 'listPrice',
    label: 'List price',
    rule: priceRule,
    autoComplete: 'off',
    inputMode: 'decimal',
  },
  {
    name: 'mileageKm',
    label: 'Mileage',
    rule: (v: string) => mileageRule(v),
    autoComplete: 'off',
    inputMode: 'numeric',
  },
] as const;

type Name = (typeof FIELDS)[number]['name'];
type Values = Record<Name, string>;
type Errors = Partial<Record<Name, string>>;

const EMPTY: Values = { vin: '', make: '', model: '', year: '', listPrice: '', mileageKm: '' };

function validate(values: Values) {
  const found: Errors = {};
  for (const f of FIELDS) {
    const msg = f.rule(values[f.name]);
    if (msg) found[f.name] = msg;
  }
  return found;
}

function apiErrors(err: unknown) {
  const found: Errors = {};
  if (!(err instanceof ApiError)) return found;
  if (err.status === 409) found.vin = 'This VIN is already registered';
  if (err.status === 400) {
    for (const x of err.errors) {
      const f = FIELDS.find((f) => f.name === x.field);
      if (f) found[f.name] = x.message;
    }
  }
  return found;
}

export default function Register() {
  const { status, user } = useUser();
  const { titleRef } = useScreenTitle('Register a vehicle · Fleet');
  return (
    <section className="fleet-page">
      <h1 ref={titleRef} className="fleet-title">
        Register a vehicle
      </h1>
      {status === 'loading' ? null : hasRole(user, 'fleet-manager') ? (
        <RegisterForm />
      ) : (
        <p className="fleet-panel fleet-message">Only fleet managers can register vehicles.</p>
      )}
    </section>
  );
}

function RegisterForm() {
  const navigate = useNavigate();
  const [values, setValues] = useState<Values>(EMPTY);
  const [errors, setErrors] = useState<Errors>({});
  const [failed, setFailed] = useState(false);
  const [forbidden, setForbidden] = useState(false);
  const [sending, setSending] = useState(false);
  const form = useRef<HTMLFormElement>(null);

  const focusFirstInvalid = (found: Errors) => {
    const first = FIELDS.find((f) => found[f.name]);
    if (first) form.current?.querySelector<HTMLInputElement>(`[name="${first.name}"]`)?.focus();
  };

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (sending) return;
    const found = validate(values);
    setErrors(found);
    setFailed(false);
    setForbidden(false);
    if (Object.keys(found).length > 0) return focusFirstInvalid(found);
    setSending(true);
    try {
      const v = await registerVehicle({
        vin: normaliseVin(values.vin),
        make: values.make.trim(),
        model: values.model.trim(),
        year: Number(values.year),
        listPrice: values.listPrice.trim(),
        mileageKm: Number(values.mileageKm),
      });
      navigate(`/fleet/${v.id}`);
    } catch (err) {
      const fromApi = apiErrors(err);
      const denied = err instanceof ApiError && err.status === 403;
      setErrors(fromApi);
      setForbidden(denied);
      setFailed(!denied && Object.keys(fromApi).length === 0);
      focusFirstInvalid(fromApi);
      setSending(false);
    }
  }

  return (
    <form ref={form} className="fleet-panel fleet-form" noValidate onSubmit={submit}>
      {FIELDS.map((f) => (
        <div className="fleet-field" key={f.name}>
          <label htmlFor={`fleet-${f.name}`}>{f.label}</label>
          <input
            id={`fleet-${f.name}`}
            className="fleet-control"
            name={f.name}
            value={values[f.name]}
            autoComplete={f.autoComplete}
            inputMode={'inputMode' in f ? f.inputMode : undefined}
            aria-invalid={errors[f.name] ? true : undefined}
            aria-describedby={errors[f.name] ? `fleet-${f.name}-error` : undefined}
            onChange={(e) => setValues({ ...values, [f.name]: e.target.value })}
          />
          <p className="fleet-error" id={`fleet-${f.name}-error`}>
            {errors[f.name]}
          </p>
        </div>
      ))}
      {forbidden && (
        <p className="fleet-error fleet-error-box" role="alert">
          {FORBIDDEN}
        </p>
      )}
      {failed && (
        <p className="fleet-error fleet-error-box" role="alert">
          The vehicle was not registered. Your values are kept, try again.
        </p>
      )}
      <button className="fleet-button fleet-button-primary" type="submit" disabled={sending}>
        Register vehicle
      </button>
    </form>
  );
}
