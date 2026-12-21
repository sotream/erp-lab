import { useLayoutEffect, useId, useRef, useState } from 'react';
import { Dialog } from '@erp/ui';
import { ApiError, issueCreditNote } from './api';
import type { FormProps } from './form-props';
import { cents } from './format';

const NOT_ALLOWED = 'You are not allowed to issue credit notes.';
const NOT_ISSUED = 'The credit note was not issued. Try again.';
type Field = 'amount' | 'reason';

export default function CreditNoteForm({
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
  const creditable = i.creditable ?? '0.00';
  const formId = useId();
  const [amount, setAmount] = useState('');
  const [reason, setReason] = useState('');
  const [error, setError] = useState<Partial<Record<Field, string>>>({});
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

  function rejected(e?: { field: string; message: string }) {
    const field: Field = e?.field === 'reason' ? 'reason' : 'amount';
    setError({ [field]: e?.message ?? 'Check the credit note' });
    focusId.current = `billing-credit-${field}`;
  }

  // `confirming` drops only when the request fails, so the answer lands on the fields.
  function failed(err: unknown) {
    const status = err instanceof ApiError ? err.status : 0;
    focusId.current = 'billing-credit-continue';
    setConfirming(false);
    if (status === 409) onStale();
    else if (status === 404) onMissing();
    else if (status === 422) rejected((err as ApiError).errors[0]);
    else onAlert(status === 403 ? NOT_ALLOWED : NOT_ISSUED);
  }

  async function send() {
    if (sending.current) return;
    sending.current = true;
    const current = begin();
    onAlert('');
    setError({});
    setBusy(true);
    try {
      const next = await issueCreditNote(i.id, {
        amount: amount.trim(),
        reason: reason.trim(),
        version: i.version,
      });
      if (current()) onDone(next);
    } catch (err) {
      if (current()) failed(err);
    } finally {
      sending.current = false;
      setBusy(false);
    }
  }

  function submit() {
    const a = amount.trim();
    const valid = /^\d+(\.\d{1,2})?$/.test(a) && cents(a) > 0n && cents(a) <= cents(creditable);
    const bad: Partial<Record<Field, string>> = {};
    if (!valid) bad.amount = `Enter an amount up to ${creditable}`;
    if (!reason.trim()) bad.reason = 'Enter a reason';
    setError(bad);
    const first = bad.amount ? 'amount' : bad.reason ? 'reason' : null;
    if (first) document.getElementById(`billing-credit-${first}`)?.focus();
    else setConfirming(true);
  }

  const back = () => {
    focusId.current = 'billing-credit-continue';
    setConfirming(false);
  };

  const props = (field: Field) => ({
    id: `billing-credit-${field}`,
    className: 'billing-control',
    'aria-invalid': error[field] ? true : undefined,
    'aria-describedby': error[field]
      ? `billing-credit-${field}-error`
      : field === 'amount'
        ? 'billing-credit-hint'
        : undefined,
  });

  return (
    <Dialog
      title="Issue credit note"
      onClose={onClose}
      returnFocusTo={returnFocusTo}
      focusFallback={focusFallback}
      busy={busy}
      dirty={amount !== '' || reason !== ''}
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
              Issue
            </button>
          </>
        ) : (
          <>
            <button className="billing-button" type="button" disabled={busy} onClick={onClose}>
              Cancel
            </button>
            <button
              id="billing-credit-continue"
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
          Issue a credit note of {amount.trim()}? The amount goes to the contract&apos;s credit
          balance and pays its open invoices, oldest first. This cannot be undone.
        </p>
      ) : (
        <form
          id={formId}
          className="billing-form"
          noValidate
          onSubmit={(e) => {
            e.preventDefault();
            if (!sending.current) submit();
          }}
        >
          <div className="billing-field">
            <label htmlFor="billing-credit-amount">Amount</label>
            <input
              {...props('amount')}
              inputMode="decimal"
              autoComplete="off"
              value={amount}
              onChange={(e) => setAmount(e.target.value)}
            />
            <p className="billing-hint" id="billing-credit-hint">
              Up to {creditable}
            </p>
            <p className="billing-error" id="billing-credit-amount-error">
              {error.amount ?? ''}
            </p>
          </div>
          <div className="billing-field">
            <label htmlFor="billing-credit-reason">Reason</label>
            <input
              {...props('reason')}
              type="text"
              maxLength={500}
              value={reason}
              onChange={(e) => setReason(e.target.value)}
            />
            <p className="billing-error" id="billing-credit-reason-error">
              {error.reason ?? ''}
            </p>
          </div>
        </form>
      )}
    </Dialog>
  );
}
