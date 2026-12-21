import { Dialog } from '@erp/ui';
import { useId, useRef, useState, type FormEvent, type RefObject } from 'react';
import type { Damage, FieldError } from './api';
import { DamageRows, Field, useDamageRows, useStepFocus, type Errors } from './DamageRows';
import { odometerRule } from './vehicle-rules';

/** `send` resolves to field errors from the server (400, 422) or null when it handled the outcome itself. */
export function ReturnForm({
  mileageKm,
  locked,
  alert,
  send,
  onClose,
  returnFocusTo,
  focusFallback,
}: {
  mileageKm: number;
  locked: boolean;
  alert?: string;
  onClose: () => void;
  returnFocusTo: RefObject<HTMLElement | null>;
  focusFallback: () => void;
  send: (odometerKm: number, damages: Damage[]) => Promise<FieldError[] | null>;
}) {
  const [odometer, setOdometer] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const formId = useId();
  const { stepText, setFocusId } = useStepFocus(confirming);
  const d = useDamageRows(setFocusId);
  const sending = useRef(false);

  const idOf = (name: string) => d.idOf(name) ?? 'fleet-ret-odometer';

  const validate = () => {
    const e = d.validate();
    const odo = odometerRule(odometer, mileageKm);
    return odo ? { 'fleet-ret-odometer': odo, ...e } : e;
  };

  const submit = (ev: FormEvent) => {
    ev.preventDefault();
    const e = validate();
    setErrors(e);
    const first = Object.keys(e)[0];
    if (first) setFocusId(first);
    else setConfirming(true);
  };

  const back = () => {
    setFocusId('fleet-ret-continue');
    setConfirming(false);
  };

  // `confirming` stays true while the request runs and drops only when it fails, so the error lands on the fields.
  const confirm = async () => {
    if (sending.current) return;
    sending.current = true;
    setBusy(true);
    try {
      const fields = await send(Number(odometer.trim()), d.payload());
      const e: Errors = {};
      for (const f of fields ?? []) e[idOf(f.field)] ??= f.message;
      setErrors(e);
      setFocusId(Object.keys(e)[0] ?? 'fleet-ret-continue');
      setConfirming(false);
    } finally {
      sending.current = false;
      setBusy(false);
    }
  };

  const off = locked || busy;

  return (
    <Dialog
      title="Record return"
      onClose={onClose}
      returnFocusTo={returnFocusTo}
      focusFallback={focusFallback}
      busy={busy}
      dirty={odometer !== '' || d.rows.length > 0}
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
              id="fleet-ret-continue"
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
          Record the return? The contract will be closed and this cannot be undone. A return before
          the contract end can be an early termination: the final invoice then adds the remaining
          principal of the installments not yet issued and a 3 % penalty.
        </p>
      ) : (
        <form id={formId} className="fleet-return-form" noValidate onSubmit={submit}>
          <Field
            id="fleet-ret-odometer"
            label="Odometer (km)"
            value={odometer}
            error={errors['fleet-ret-odometer']}
            disabled={off}
            onChange={setOdometer}
          />
          <DamageRows d={d} errors={errors} off={off} />
        </form>
      )}
    </Dialog>
  );
}
