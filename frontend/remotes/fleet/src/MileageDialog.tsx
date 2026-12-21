import { Dialog } from '@erp/ui';
import { useLayoutEffect, useId, useRef, useState, type FormEvent, type RefObject } from 'react';
import { mileageRule } from './vehicle-rules';

/** `send` resolves to the server's message for the reading (422) or null when the screen handled the outcome. */
export function MileageDialog({
  mileageKm,
  alert,
  send,
  onClose,
  returnFocusTo,
  focusFallback,
}: {
  mileageKm: number;
  alert?: string;
  send: (km: number) => Promise<string | null>;
  onClose: () => void;
  returnFocusTo: RefObject<HTMLElement | null>;
  focusFallback: () => void;
}) {
  const formId = useId();
  const [value, setValue] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const sending = useRef(false);
  const focusId = useRef<string | null>(null);

  // A focus request comes with a state change, so this render's effect finds the enabled element.
  useLayoutEffect(() => {
    if (focusId.current && !busy) {
      document.getElementById(focusId.current)?.focus();
      focusId.current = null;
    }
  });

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (sending.current) return;
    const msg = mileageRule(value, mileageKm);
    setError(msg);
    if (msg) {
      document.getElementById('fleet-reading')?.focus();
      return;
    }
    sending.current = true;
    setBusy(true);
    try {
      const m = await send(Number(value.trim()));
      if (m) setError(m);
      focusId.current = m ? 'fleet-reading' : 'fleet-reading-save';
    } finally {
      sending.current = false;
      setBusy(false);
    }
  };

  return (
    <Dialog
      title="Record mileage"
      onClose={onClose}
      returnFocusTo={returnFocusTo}
      focusFallback={focusFallback}
      busy={busy}
      dirty={value !== ''}
      alert={alert}
      actions={
        <>
          <button className="fleet-button" type="button" disabled={busy} onClick={onClose}>
            Cancel
          </button>
          <button
            id="fleet-reading-save"
            className="fleet-button fleet-button-primary"
            type="submit"
            form={formId}
            disabled={busy}
          >
            Save
          </button>
        </>
      }
    >
      <form id={formId} className="fleet-field" noValidate onSubmit={(e) => void submit(e)}>
        <label htmlFor="fleet-reading">Mileage reading</label>
        <input
          id="fleet-reading"
          className="fleet-control"
          name="mileageKm"
          inputMode="numeric"
          autoComplete="off"
          value={value}
          disabled={busy}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? 'fleet-reading-error' : undefined}
          onChange={(e) => setValue(e.target.value)}
        />
        {error && (
          <p className="fleet-error" id="fleet-reading-error">
            {error}
          </p>
        )}
      </form>
    </Dialog>
  );
}
