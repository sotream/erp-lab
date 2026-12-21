import { Dialog } from '@erp/ui';
import { useEffect, useId, useRef, useState, type FormEvent, type RefObject } from 'react';
import { listInStock, type Damage, type FieldError, type Vehicle } from './api';
import { DamageRows, Field, useDamageRows, useStepFocus, type Errors } from './DamageRows';
import { odometerRule, priceBand } from './vehicle-rules';

const SELECT = 'fleet-swap-vehicle';
const ODOMETER = 'fleet-ret-odometer';

async function loadAll(lower: string, upper: string) {
  const cars: Vehicle[] = [];
  for (let page = 0; ; page++) {
    const p = await listInStock(lower, upper, page);
    cars.push(...p.items);
    if (!p.items.length || cars.length >= p.total) return cars;
  }
}

/** Every page of the in-stock vehicles inside the band; `tick` reloads them (a 409 or "Retry"). */
function useReplacements(band: { lower: string; upper: string } | null, tick: number) {
  const [retry, setRetry] = useState(0);
  const key = `${band?.lower}|${band?.upper}|${tick}|${retry}`;
  // The result belongs to the request `key`; any other key means a load is running.
  const [result, setResult] = useState<{ key: string; cars: Vehicle[] | null }>({
    key: '',
    cars: [],
  });
  useEffect(() => {
    if (!band) return;
    let live = true;
    loadAll(band.lower, band.upper).then(
      (cars) => live && setResult({ key, cars }),
      () => live && setResult({ key, cars: null }),
    );
    return () => {
      live = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- `key` covers band, tick and retry
  }, [key]);
  const done = result.key === key;
  const status = !band || (done && !result.cars) ? 'failed' : done ? 'ok' : 'loading';
  const cars = done && result.cars ? result.cars : [];
  return { cars, status, retry: () => setRetry((n) => n + 1) } as const;
}

function Choice({
  band,
  list,
  value,
  error,
  disabled,
  onChange,
}: {
  band: { lower: string; upper: string } | null;
  list: ReturnType<typeof useReplacements>;
  value: string;
  error?: string;
  disabled: boolean;
  onChange: (id: string) => void;
}) {
  const { cars, status, retry } = list;
  return (
    <>
      {status === 'failed' && (
        <p className="fleet-error" role="alert">
          The replacement vehicles could not be loaded.{' '}
          <button className="fleet-button" type="button" onClick={retry}>
            Retry
          </button>
        </p>
      )}
      {band && status === 'ok' && cars.length === 0 && (
        <p>
          No vehicle in stock between {band.lower} and {band.upper}
        </p>
      )}
      <div className="fleet-field">
        <label htmlFor={SELECT}>Replacement vehicle</label>
        <select
          id={SELECT}
          className="fleet-control"
          value={value}
          disabled={disabled}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${SELECT}-error` : undefined}
          onChange={(e) => onChange(e.target.value)}
        >
          <option value="">{status === 'loading' ? 'Loading…' : 'Choose a vehicle'}</option>
          {cars.map((c) => (
            <option key={c.id} value={c.id}>
              {`${c.make} ${c.model} · ${c.vin} · ${c.listPrice}`}
            </option>
          ))}
        </select>
        {error && (
          <p className="fleet-error" id={`${SELECT}-error`}>
            {error}
          </p>
        )}
      </div>
    </>
  );
}

/** `send` resolves to field errors from the server (400, 422) or null when it handled the outcome itself. */
export function SwapForm({
  leaseListPrice,
  mileageKm,
  locked,
  alert,
  reloadTick,
  send,
  onClose,
  returnFocusTo,
  focusFallback,
}: {
  leaseListPrice: string;
  mileageKm: number;
  locked: boolean;
  alert?: string;
  reloadTick: number;
  onClose: () => void;
  returnFocusTo: RefObject<HTMLElement | null>;
  focusFallback: () => void;
  send: (
    replacement: Vehicle,
    odometerKm: number,
    damages: Damage[],
  ) => Promise<FieldError[] | null>;
}) {
  const band = priceBand(leaseListPrice);
  const list = useReplacements(band, reloadTick);
  const { cars } = list;
  const [choice, setChoice] = useState('');
  const [odometer, setOdometer] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const formId = useId();
  const { stepText, setFocusId } = useStepFocus(confirming);
  const d = useDamageRows(setFocusId);
  const sending = useRef(false);

  // A car that left the list (reloaded after a 409) is no longer chosen.
  const picked = cars.find((c) => c.id === choice);
  const idOf = (name: string) =>
    name === 'replacementVehicleId' ? SELECT : (d.idOf(name) ?? ODOMETER);

  const submit = (ev: FormEvent) => {
    ev.preventDefault();
    const e: Errors = {};
    if (!picked) e[SELECT] = 'Choose a replacement vehicle';
    const odo = odometerRule(odometer, mileageKm);
    if (odo) e[ODOMETER] = odo;
    Object.assign(e, d.validate());
    setErrors(e);
    const first = Object.keys(e)[0];
    if (first) setFocusId(first);
    else setConfirming(true);
  };

  const back = () => {
    setFocusId('fleet-swap-continue');
    setConfirming(false);
  };

  // `confirming` stays true while the request runs and drops only when it fails, so the error lands on the fields.
  const confirm = async () => {
    if (sending.current || !picked) return;
    sending.current = true;
    setBusy(true);
    try {
      const fields = await send(picked, Number(odometer.trim()), d.payload());
      const e: Errors = {};
      for (const f of fields ?? []) e[idOf(f.field)] ??= f.message;
      setErrors(e);
      setFocusId(Object.keys(e)[0] ?? 'fleet-swap-continue');
      setConfirming(false);
    } finally {
      sending.current = false;
      setBusy(false);
    }
  };

  const off = locked || busy;
  const error = errors[SELECT];

  return (
    <Dialog
      title="Swap vehicle"
      onClose={onClose}
      returnFocusTo={returnFocusTo}
      focusFallback={focusFallback}
      busy={busy}
      dirty={!!picked || odometer !== '' || d.rows.length > 0}
      onBack={confirming ? back : undefined}
      alert={alert}
      actions={
        confirming ? (
          <>
            <button className="fleet-button" type="button" disabled={off} onClick={back}>
              Back
            </button>
            <button
              className="fleet-button fleet-button-primary"
              type="button"
              disabled={off}
              onClick={() => void confirm()}
            >
              Confirm
            </button>
          </>
        ) : (
          <>
            <button className="fleet-button" type="button" disabled={busy} onClick={onClose}>
              Cancel
            </button>
            <button
              id="fleet-swap-continue"
              className="fleet-button fleet-button-primary"
              type="submit"
              form={formId}
              disabled={off}
            >
              Continue
            </button>
          </>
        )
      }
    >
      {confirming ? (
        <p ref={stepText} tabIndex={-1}>
          {`Swap the vehicle? The contract continues with ${picked?.vin ?? ''}. The old vehicle goes to ${
            d.rows.length ? 'In service' : 'In stock'
          }, and excess km and damages are billed on a separate invoice. This cannot be undone.`}
        </p>
      ) : (
        <form id={formId} className="fleet-return-form" noValidate onSubmit={submit}>
          {band && (
            <p>
              Price band: {band.lower} to {band.upper} EUR, from the leased price {leaseListPrice}
            </p>
          )}
          <Choice
            band={band}
            list={list}
            value={picked?.id ?? ''}
            error={error}
            disabled={off}
            onChange={setChoice}
          />
          <Field
            id={ODOMETER}
            label="Odometer (km)"
            value={odometer}
            error={errors[ODOMETER]}
            disabled={off}
            onChange={setOdometer}
          />
          <DamageRows d={d} errors={errors} off={off} />
        </form>
      )}
    </Dialog>
  );
}
