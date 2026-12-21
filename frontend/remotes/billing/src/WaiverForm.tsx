import { useLayoutEffect, useId, useRef, useState } from 'react';
import { Dialog } from '@erp/ui';
import { ApiError, waiveFees } from './api';
import type { FormProps } from './form-props';
import { cents } from './format';

export default function WaiverForm({
  i,
  alert,
  onDone,
  onStale,
  onMissing,
  begin,
  onAlert,
  onClose,
  returnFocusTo,
  focusFallback,
}: FormProps) {
  const formId = useId();
  const [reason, setReason] = useState('');
  const [error, setError] = useState('');
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const sending = useRef(false);
  const stepText = useRef<HTMLParagraphElement>(null);
  const focusId = useRef<string | null>(null);

  useLayoutEffect(() => {
    if (focusId.current && !confirming) {
      const el = document.getElementById(focusId.current);
      el?.focus();
      // a disabled element ignores focus: keep the request for the render that enables it
      if (!el || document.activeElement === el) focusId.current = null;
    }
  });
  useLayoutEffect(() => {
    if (confirming) stepText.current?.focus();
  }, [confirming]);

  // the smaller of late fees and outstanding, as the server waives it
  const amount = cents(i.lateFees) < cents(i.outstanding) ? i.lateFees : i.outstanding;

  // `confirming` drops only when the request fails, so the answer lands on the fields.
  function failed(err: unknown) {
    const status = err instanceof ApiError ? err.status : 0;
    focusId.current = 'billing-waive-continue';
    setConfirming(false);
    if (status === 409) onStale();
    else if (status === 404) onMissing();
    else if (status === 422) {
      setError(
        (err as ApiError).errors.find((x) => x.field === 'reason')?.message ?? 'Check the reason',
      );
      focusId.current = 'billing-reason';
    } else {
      onAlert(
        status === 403
          ? 'You are not allowed to waive late fees.'
          : 'The late fees were not waived. Try again.',
      );
    }
  }

  async function send() {
    if (sending.current) return;
    sending.current = true;
    const current = begin();
    onAlert('');
    setError('');
    setBusy(true);
    try {
      const next = await waiveFees(i.id, { reason: reason.trim(), version: i.version });
      if (current()) onDone(next);
    } catch (err) {
      if (current()) failed(err);
    } finally {
      sending.current = false;
      setBusy(false);
    }
  }

  const back = () => {
    focusId.current = 'billing-waive-continue';
    setConfirming(false);
  };

  return (
    <Dialog
      title="Waive late fees"
      onClose={onClose}
      returnFocusTo={returnFocusTo}
      focusFallback={focusFallback}
      busy={busy}
      dirty={reason !== ''}
      onBack={confirming ? back : undefined}
      alert={alert}
      actions={
        confirming ? (
          <>
            <button className="billing-button" type="button" disabled={busy} onClick={back}>
              Back
            </button>
            <button
              className="billing-button billing-button-primary"
              type="button"
              disabled={busy}
              onClick={() => void send()}
            >
              Waive fees
            </button>
          </>
        ) : (
          <>
            <button className="billing-button" type="button" disabled={busy} onClick={onClose}>
              Cancel
            </button>
            <button
              id="billing-waive-continue"
              className="billing-button billing-button-primary"
              type="submit"
              form={formId}
              disabled={busy}
            >
              Continue
            </button>
          </>
        )
      }
    >
      {confirming ? (
        <p ref={stepText} tabIndex={-1}>
          Waive late fees of {amount}? No more late fees will be charged on this invoice. This
          cannot be undone.
        </p>
      ) : (
        <form
          id={formId}
          className="billing-form"
          noValidate
          onSubmit={(e) => {
            e.preventDefault();
            if (!reason.trim()) {
              setError('Enter a reason');
              document.getElementById('billing-reason')?.focus();
            } else {
              setError('');
              setConfirming(true);
            }
          }}
        >
          <div className="billing-field">
            <label htmlFor="billing-reason">Reason</label>
            <input
              id="billing-reason"
              className="billing-control"
              maxLength={500}
              autoComplete="off"
              value={reason}
              aria-invalid={error ? true : undefined}
              aria-describedby={error ? 'billing-reason-error' : undefined}
              onChange={(e) => setReason(e.target.value)}
            />
            <p className="billing-error" id="billing-reason-error">
              {error}
            </p>
          </div>
        </form>
      )}
    </Dialog>
  );
}
