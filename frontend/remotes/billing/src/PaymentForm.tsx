import { useLayoutEffect, useId, useRef, useState } from 'react';
import { Dialog } from '@erp/ui';
import { ApiError, recordPayment } from './api';
import type { FormProps } from './form-props';
import { todayBerlin } from './format';

type Field = 'amount' | 'paidOn';

export default function PaymentForm({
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
  const [today] = useState(todayBerlin);
  // An untouched amount follows the reloaded outstanding amount; retyping the original clears the typed value.
  const [typed, setTyped] = useState<string | null>(null);
  if (typed === i.outstanding) setTyped(null);
  const amount = typed ?? i.outstanding;
  const [paidOn, setPaidOn] = useState(today);
  const [error, setError] = useState<{ field: Field; message: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const sending = useRef(false);
  const focusId = useRef<string | null>(null);

  // A focus request comes with a state change, so this render's effect finds the enabled element.
  useLayoutEffect(() => {
    if (focusId.current && !busy) {
      const el = document.getElementById(focusId.current);
      el?.focus();
      // a disabled element ignores focus: keep the request for the render that enables it
      if (!el || document.activeElement === el) focusId.current = null;
    }
  });

  function failed(err: unknown) {
    const status = err instanceof ApiError ? err.status : 0;
    focusId.current = 'billing-payment-save';
    if (status === 409) onStale();
    else if (status === 404) onMissing();
    else if (status === 403) onAlert('You are not allowed to record payments.');
    else if (status === 422) {
      const e = (err as ApiError).errors[0];
      const field: Field = e?.field === 'paidOn' ? 'paidOn' : 'amount';
      setError({ field, message: e?.message ?? 'Check the payment' });
      focusId.current = `billing-${field}`;
    } else onAlert('The payment was not recorded. Try again.');
  }

  async function save() {
    if (sending.current) return;
    sending.current = true;
    const current = begin();
    onAlert('');
    setError(null);
    setBusy(true);
    try {
      const next = await recordPayment(i.id, { amount: amount.trim(), paidOn, version: i.version });
      if (current()) onDone(next);
    } catch (err) {
      if (current()) failed(err);
    } finally {
      sending.current = false;
      setBusy(false);
    }
  }

  const props = (field: Field) => ({
    id: `billing-${field}`,
    className: 'billing-control',
    'aria-invalid': error?.field === field ? true : undefined,
    'aria-describedby': error?.field === field ? `billing-${field}-error` : undefined,
  });

  return (
    <Dialog
      title="Record payment"
      onClose={onClose}
      returnFocusTo={returnFocusTo}
      focusFallback={focusFallback}
      busy={busy}
      dirty={amount !== i.outstanding || paidOn !== today}
      alert={alert}
      actions={
        <>
          <button className="billing-button" type="button" disabled={busy} onClick={onClose}>
            Cancel
          </button>
          <button
            id="billing-payment-save"
            className="billing-button billing-button-primary"
            type="submit"
            form={formId}
            disabled={busy}
          >
            Save
          </button>
        </>
      }
    >
      <form
        id={formId}
        className="billing-form"
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          void save();
        }}
      >
        <div className="billing-field">
          <label htmlFor="billing-amount">Amount</label>
          <input
            {...props('amount')}
            inputMode="decimal"
            autoComplete="off"
            value={amount}
            onChange={(e) => setTyped(e.target.value)}
          />
          <p className="billing-error" id="billing-amount-error">
            {error?.field === 'amount' ? error.message : ''}
          </p>
        </div>
        <div className="billing-field">
          <label htmlFor="billing-paidOn">Payment date</label>
          <input
            {...props('paidOn')}
            type="date"
            max={today}
            value={paidOn}
            onChange={(e) => setPaidOn(e.target.value)}
          />
          <p className="billing-error" id="billing-paidOn-error">
            {error?.field === 'paidOn' ? error.message : ''}
          </p>
        </div>
      </form>
    </Dialog>
  );
}
