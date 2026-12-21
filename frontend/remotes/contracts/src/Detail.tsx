import { useCallback, useEffect, useRef, useState, type MouseEvent, type RefObject } from 'react';
import { hasRole, useUser } from '@erp/auth';
import { Icon } from '@erp/icons';
import { Badge, Dialog, Facts, useScreenTitle } from '@erp/ui';
import { Link, useParams } from 'react-router';
import {
  ApiError,
  buyoutContract,
  cancelContract,
  getContract,
  signContract,
  type Contract,
} from './api';
import { STATUS_LABEL, TONE, berlinDate, formatDateTime, formatRate, todayBerlin } from './format';
import Schedule from './Schedule';
import Swaps from './Swaps';

type View =
  { kind: 'loading' } | { kind: 'missing' } | { kind: 'error' } | { kind: 'ok'; c: Contract };

const STALE = 'This contract was changed by someone else. It has been reloaded.';

// The label of the cancel action the contract offers right now; empty when it offers none.
function cancelLabelOf(c: Contract) {
  const started = c.startDate <= todayBerlin();
  return c.status === 'DRAFT'
    ? 'Cancel draft'
    : c.status === 'SIGNING' || (c.status === 'SIGNED' && !started)
      ? 'Cancel contract'
      : '';
}

type Kind = 'cancel' | 'buyout';

const buyoutOffered = (c: Contract) =>
  c.status === 'SIGNED' && !!c.buyoutFrom && todayBerlin() >= c.buyoutFrom;

// Whether the dialog of this kind is still offered by the contract (and the user).
const offered = (c: Contract, kind: Kind, can: boolean) =>
  can && (kind === 'cancel' ? !!cancelLabelOf(c) : buyoutOffered(c));

// The message a status change deserves: `note` goes to the status region, `alert` to the page alert.
function transition(prev: string, c: Contract): { note?: string; alert?: string } {
  const to = c.status;
  if (prev === 'SIGNING' && to === 'SIGNED') return { note: 'Contract signed' };
  if (prev === 'SIGNING' && to === 'CANCELLED' && c.cancellation?.cancelledBy === 'system')
    return { note: c.cancellation.reason };
  if (prev !== 'BUYING_OUT') return {};
  if (to === 'CLOSED') return { note: 'Contract bought out' };
  if (to === 'SIGNED')
    return { alert: 'The buyout did not go through. Check the vehicle and try again.' };
  if (to === 'RETURNING')
    return { alert: 'The buyout did not go through: the vehicle was returned.' };
  return {};
}

type FormProps = {
  c: Contract;
  alert?: string;
  onDone: (c: Contract, kind: Kind) => void;
  onStale: () => void;
  onMissing: () => void;
  onAttempt: () => void;
  onAlert: (message: string) => void;
  onClose: () => void;
  returnFocusTo: RefObject<HTMLElement | null>;
  focusFallback: () => void;
};

function CancelForm({
  c,
  alert,
  onDone,
  onStale,
  onMissing,
  onAttempt,
  onAlert,
  onClose,
  returnFocusTo,
  focusFallback,
}: FormProps) {
  const [reason, setReason] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const sending = useRef(false);
  const input = useRef<HTMLInputElement>(null);
  const focusId = useRef<string | null>(null);

  // A disabled button loses focus, so after a failed request it goes back to where the user was.
  useEffect(() => {
    if (focusId.current && !busy) {
      document.getElementById(focusId.current)?.focus();
      focusId.current = null;
    }
  });

  function failed(err: unknown) {
    const status = err instanceof ApiError ? err.status : 0;
    const handler = { 409: onStale, 404: onMissing }[status];
    if (handler) handler();
    else if (status === 422) {
      setError(
        (err as ApiError).errors.find((x) => x.field === 'reason')?.message ?? 'Check the reason',
      );
      focusId.current = 'contracts-reason';
    } else
      onAlert(
        status === 403
          ? 'You are not allowed to cancel this contract.'
          : 'The contract was not cancelled. Try again.',
      );
  }

  async function cancel() {
    if (sending.current) return;
    const text = reason.trim();
    onAttempt();
    if (!text) {
      setError('Enter a reason');
      input.current?.focus();
      return;
    }
    setError('');
    sending.current = true;
    setBusy(true);
    focusId.current = 'contracts-cancel-confirm';
    try {
      onDone(await cancelContract(c.id, { reason: text, version: c.version }), 'cancel');
      focusId.current = null;
    } catch (err) {
      failed(err);
    } finally {
      sending.current = false;
      setBusy(false);
    }
  }

  return (
    <Dialog
      title={cancelLabelOf(c)}
      onClose={onClose}
      returnFocusTo={returnFocusTo}
      focusFallback={focusFallback}
      busy={busy}
      dirty={reason !== ''}
      alert={alert}
      actions={
        <>
          <button className="contracts-button" type="button" disabled={busy} onClick={onClose}>
            Keep contract
          </button>
          <button
            id="contracts-cancel-confirm"
            className="contracts-button contracts-button-primary"
            type="button"
            disabled={busy}
            onClick={() => void cancel()}
          >
            Confirm
          </button>
        </>
      }
    >
      {/* No form and no submit button: Enter in "Reason" sends nothing, only "Confirm" cancels. */}
      <div className="contracts-form">
        <div className="contracts-field">
          <label htmlFor="contracts-reason">Reason</label>
          <input
            ref={input}
            id="contracts-reason"
            className="contracts-control"
            maxLength={500}
            autoComplete="off"
            value={reason}
            aria-invalid={error ? true : undefined}
            aria-describedby={error ? 'contracts-reason-error' : undefined}
            onChange={(e) => setReason(e.target.value)}
          />
          <p className="contracts-error" id="contracts-reason-error">
            {error}
          </p>
        </div>
      </div>
    </Dialog>
  );
}

function BuyoutForm({
  c,
  alert,
  onDone,
  onStale,
  onMissing,
  onAttempt,
  onAlert,
  onClose,
  returnFocusTo,
  focusFallback,
}: FormProps) {
  const [busy, setBusy] = useState(false);
  const sending = useRef(false);
  const refocus = useRef(false);

  // A disabled button loses focus, so after a failed request it goes back to "Confirm".
  useEffect(() => {
    if (refocus.current && !busy) {
      document.getElementById('contracts-buyout-confirm')?.focus();
      refocus.current = false;
    }
  });

  async function buyout() {
    if (sending.current) return;
    onAttempt();
    sending.current = true;
    setBusy(true);
    refocus.current = true;
    try {
      onDone(await buyoutContract(c.id, { version: c.version }), 'buyout');
      refocus.current = false;
    } catch (err) {
      const status = err instanceof ApiError ? err.status : 0;
      const handler = { 409: onStale, 404: onMissing }[status];
      if (handler) handler();
      else
        onAlert(
          status === 403
            ? 'You are not allowed to buy out this contract.'
            : 'The buyout was not requested. Try again.',
        );
    } finally {
      sending.current = false;
      setBusy(false);
    }
  }

  return (
    <Dialog
      title="Buy out vehicle"
      onClose={onClose}
      returnFocusTo={returnFocusTo}
      focusFallback={focusFallback}
      busy={busy}
      alert={alert}
      actions={
        <>
          <button className="contracts-button" type="button" disabled={busy} onClick={onClose}>
            Keep lease
          </button>
          <button
            id="contracts-buyout-confirm"
            className="contracts-button contracts-button-primary"
            type="button"
            disabled={busy}
            onClick={() => void buyout()}
          >
            Confirm
          </button>
        </>
      }
    >
      <Facts
        prefix="contracts"
        items={[
          ['Vehicle', `${c.vehicle.make} ${c.vehicle.model}`],
          ['VIN', c.vehicle.vin],
          ['Residual value', c.residualValue],
        ]}
      />
      <p>
        Billing adds the principal of installments not yet issued and, after the contract end, rent
        per day. Unpaid invoices stay payable. The vehicle is sold and the contract closes. This
        cannot be undone.
      </p>
    </Dialog>
  );
}

function ContractView({ id }: { id: string }) {
  const { user } = useUser();
  const canCancel = hasRole(user, 'sales') || hasRole(user, 'admin');
  const canSign = hasRole(user, 'sales');
  const [view, setView] = useState<View>({ kind: 'loading' });
  const [pageAlert, setPageAlert] = useState('');
  // The open cancel dialog, its opener and its own message (design D4, D6).
  const [dialog, setDialog] = useState<Kind | ''>('');
  const [dialogMsg, setDialogMsg] = useState('');
  const opener = useRef<HTMLElement | null>(null);
  // What a poll needs to know about the dialog; updated after each commit.
  const latest = useRef({ dialog, dialogMsg, canCancel });
  useEffect(() => {
    latest.current = { dialog, dialogMsg, canCancel };
  });
  const [done, setDone] = useState<Kind | ''>('');
  const [note, setNote] = useState('');
  const [signAlert, setSignAlert] = useState('');
  const [timedOut, setTimedOut] = useState(false);
  const last = useRef('');
  const expired = useRef(false);
  const timer = useRef<ReturnType<typeof setInterval>>(undefined);
  const reload = useRef<() => Promise<void>>(undefined);
  // Bumped on unmount and on every user action: responses started before that are dropped.
  const gen = useRef(0);
  const pending = useRef(false);
  const attempt = useRef(0); // `gen` when the open dialog last sent a request
  const [signSending, setSignSending] = useState(false);
  const bump = () => {
    gen.current++;
    pending.current = false;
  };
  // Every contract that reaches the screen goes through here. Polling is started and stopped here, not in an
  // effect, so it does not depend on when React flushes effects.
  const show = useCallback((c: Contract, fromSubmit = false) => {
    const t = transition(last.current, c);
    if (t.note) setNote(t.note);
    if (t.alert) setPageAlert(t.alert);
    last.current = c.status;
    if (c.status !== 'SIGNING' && c.status !== 'BUYING_OUT') {
      clearInterval(timer.current);
      timer.current = undefined;
      expired.current = false;
      setTimedOut(false);
    } else if (!timer.current && !expired.current) {
      // Poll every second for at most 30 s, then offer "Refresh".
      let n = 0;
      timer.current = setInterval(() => {
        if (!pending.current) void reload.current?.();
        if (++n === 30) {
          clearInterval(timer.current);
          timer.current = undefined;
          expired.current = true;
          setTimedOut(true);
        }
      }, 1000);
    }
    setView({ kind: 'ok', c });
    // A dialog whose action is no longer offered closes and leaves its message on the page.
    const l = latest.current;
    if (!fromSubmit && l.dialog && !offered(c, l.dialog, l.canCancel)) {
      setPageAlert(l.dialogMsg || STALE);
      setDialog('');
      setDialogMsg('');
    }
  }, []);
  const fail = useCallback((kind: 'missing' | 'error') => {
    setPageAlert('');
    setDialog('');
    setDialogMsg('');
    setView({ kind });
  }, []);
  // A reload keeps the current view on screen, so the cancel form (and its 409 notice) is not remounted.
  const load = useCallback(() => {
    const g = gen.current;
    pending.current = true;
    return getContract(id)
      .then(
        (c) => {
          if (g === gen.current) show(c);
        },
        (e: unknown) => {
          if (g === gen.current)
            fail(e instanceof ApiError && e.status === 404 ? 'missing' : 'error');
        },
      )
      .finally(() => {
        if (g === gen.current) pending.current = false;
      });
  }, [id, show, fail]);

  useEffect(() => {
    reload.current = load;
    void load();
    return () => {
      bump();
      clearInterval(timer.current);
      timer.current = undefined;
    };
  }, [load]);

  async function sign(c: Contract) {
    if (signSending) return;
    bump();
    const g = gen.current;
    setSignAlert('');
    setPageAlert('');
    setNote('');
    setSignSending(true);
    try {
      const next = await signContract(c.id, { version: c.version });
      if (g === gen.current) show(next);
    } catch (err) {
      if (g === gen.current) signFailed(err);
    } finally {
      if (g === gen.current) setSignSending(false);
    }
  }

  function signFailed(err: unknown) {
    const status = err instanceof ApiError ? err.status : 0;
    if (status === 409) {
      setPageAlert(STALE);
      void load();
    } else if (status === 404) fail('missing');
    else setSignAlert('The contract was not signed. Try again.');
  }

  const name = view.kind === 'missing' ? 'Contract not found' : 'Contract';
  const prefix = { loading: 'Loading: ', error: 'Error: ' }[view.kind as string] ?? '';
  const { titleRef, focusTitle } = useScreenTitle(`${prefix}${name} · Contracts`);

  useEffect(() => {
    if (done) focusTitle();
  }, [done, focusTitle]);

  const announced =
    view.kind === 'loading'
      ? 'Loading contract…'
      : note || (done === 'cancel' ? 'Contract cancelled' : '');
  const ok = view.kind === 'ok' ? view.c : null;

  return (
    <section className="contracts-page">
      <div className="contracts-bar">
        <h1 ref={titleRef} className="contracts-title">
          {name}
        </h1>
        {(view.kind === 'ok' || view.kind === 'missing') && (
          <Link className="contracts-link" to="/contracts">
            <Icon name="arrow-left" />
            Back to contracts
          </Link>
        )}
        <p className="visually-hidden" role="status">
          {announced}
        </p>
      </div>
      {view.kind === 'missing' && (
        <div className="contracts-panel contracts-message">
          <p>No contract has this id.</p>
        </div>
      )}
      {view.kind === 'error' && (
        <div className="contracts-panel contracts-message" role="alert">
          <p>The contract could not be loaded.</p>
          <button
            className="contracts-button"
            type="button"
            onClick={() => {
              setView({ kind: 'loading' });
              void load();
            }}
          >
            Retry
          </button>
        </div>
      )}
      {ok && (
        <Loaded
          c={ok}
          canCancel={canCancel}
          canSign={canSign}
          signSending={signSending}
          signAlert={signAlert}
          timedOut={timedOut}
          pageAlert={pageAlert}
          onOpen={(e, kind) => {
            opener.current = e.currentTarget;
            setDialogMsg('');
            setPageAlert('');
            setDialog(kind);
          }}
          onSign={() => void sign(ok)}
          onRefresh={() => {
            bump();
            setNote('');
            expired.current = false;
            setTimedOut(false);
            void load();
          }}
          dialog={dialog}
          formProps={{
            alert: dialogMsg || undefined,
            onDone: (next, kind) => {
              if (gen.current !== attempt.current) return; // left the screen or acted elsewhere meanwhile
              bump();
              setNote('');
              setDone(kind);
              setDialog('');
              setDialogMsg('');
              show(next, true); // a success is not a poll that removed the action
            },
            onAttempt: () => {
              bump();
              attempt.current = gen.current;
              setDone('');
              setNote('');
              setPageAlert('');
              setDialogMsg('');
            },
            // A late answer after a poll closed the dialog goes to the page.
            onAlert: (m: string) => (latest.current.dialog ? setDialogMsg(m) : setPageAlert(m)),
            onMissing: () => fail('missing'),
            onStale: () => {
              if (latest.current.dialog) setDialogMsg(STALE);
              else setPageAlert(STALE);
              void load();
            },
            onClose: () => {
              setDialog('');
              setDialogMsg('');
            },
            returnFocusTo: opener,
            focusFallback: focusTitle,
          }}
        />
      )}
    </section>
  );
}

function Loaded({
  c,
  canCancel,
  canSign,
  signSending,
  pageAlert,
  signAlert,
  timedOut,
  onOpen,
  onSign,
  onRefresh,
  dialog,
  formProps,
}: {
  c: Contract;
  canCancel: boolean;
  canSign: boolean;
  signSending: boolean;
  pageAlert: string;
  signAlert: string;
  timedOut: boolean;
  onOpen: (e: MouseEvent<HTMLElement>, kind: Kind) => void;
  onSign: () => void;
  onRefresh: () => void;
  dialog: Kind | '';
  formProps: Omit<FormProps, 'c'>;
}) {
  const v = c.vehicle;
  const x = c.cancellation;
  const cancelLabel = cancelLabelOf(c);
  return (
    <>
      {signAlert && (
        <p className="contracts-error contracts-error-box" role="alert">
          {signAlert}
        </p>
      )}
      {pageAlert && (
        <p className="contracts-error contracts-error-box" role="alert">
          {pageAlert}
        </p>
      )}
      <h2 className="contracts-subtitle">Terms</h2>
      <div className="contracts-panel">
        <Facts
          prefix="contracts"
          items={[
            ['Customer', c.customerName],
            [
              'Status',
              <Badge key="status" tone={TONE[c.status]} data-status={c.status}>
                {STATUS_LABEL[c.status]}
              </Badge>,
            ],
            ['Vehicle', `${v.make} ${v.model}`],
            ['VIN', v.vin],
            ['Leased at list price', v.listPrice],
            ['Term (months)', c.termMonths],
            ['Down payment', c.downPayment],
            ['Residual percent', c.residualPercent],
            ['Residual value', c.residualValue],
            ['Km per year', c.kmPerYear],
            ['Rate', formatRate(c.annualRate)],
            ['Start date', c.startDate],
            ['Monthly payment', c.monthlyPayment],
            ['Total payments', c.totalPayments],
            ['Total interest', c.totalInterest],
          ]}
        />
      </div>
      {x && (
        <>
          <h2 className="contracts-subtitle">Cancellation</h2>
          <div className="contracts-panel">
            <Facts
              prefix="contracts"
              items={[
                ['Reason', x.reason],
                [
                  'When',
                  <>
                    Cancelled by {x.cancelledBy} on{' '}
                    <time dateTime={x.cancelledAt}>{formatDateTime(x.cancelledAt)}</time>
                  </>,
                ],
              ]}
            />
          </div>
        </>
      )}
      {c.status === 'RETURNING' && c.returnedAt && (
        <div className="contracts-panel">
          <p>Return registered on {berlinDate(c.returnedAt)}. Waiting for the final invoice.</p>
        </div>
      )}
      {c.status === 'BUYING_OUT' && (
        <div className="contracts-panel">
          <p>Buyout requested on {c.buyout?.date}. Waiting for Fleet and Billing.</p>
          {timedOut && (
            <button className="contracts-button" type="button" onClick={onRefresh}>
              Refresh
            </button>
          )}
        </div>
      )}
      {c.status === 'CLOSED' && c.buyout && (
        <div className="contracts-panel">
          <p>Bought out on {c.buyout.date}</p>
          {c.finalInvoiceId && (
            <a
              className="contracts-link"
              href={`/billing/invoices/${encodeURIComponent(c.finalInvoiceId)}`}
            >
              Buyout invoice
            </a>
          )}
        </div>
      )}
      {c.status === 'CLOSED' && !c.buyout && c.closedAt && (
        <div className="contracts-panel">
          <p>Closed on {berlinDate(c.closedAt)}</p>
          {c.finalInvoiceId && (
            <a
              className="contracts-link"
              href={`/billing/invoices/${encodeURIComponent(c.finalInvoiceId)}`}
            >
              Final invoice
            </a>
          )}
        </div>
      )}
      {c.status === 'DRAFT' && canSign && (
        <div className="contracts-panel">
          <button
            className="contracts-button"
            type="button"
            disabled={signSending}
            onClick={onSign}
          >
            <Icon name="check" />
            Sign contract
          </button>
        </div>
      )}
      {c.status === 'SIGNING' && timedOut && (
        <div className="contracts-panel">
          <p>Signing is taking longer than expected.</p>
          <button className="contracts-button" type="button" onClick={onRefresh}>
            Refresh
          </button>
        </div>
      )}
      {cancelLabel && canCancel && (
        <div className="contracts-panel">
          <button className="contracts-button" type="button" onClick={(e) => onOpen(e, 'cancel')}>
            <Icon name="x" />
            {cancelLabel}
          </button>
        </div>
      )}
      {canCancel && c.status === 'SIGNED' && c.buyoutFrom && (
        <div className="contracts-panel">
          {buyoutOffered(c) ? (
            <button className="contracts-button" type="button" onClick={(e) => onOpen(e, 'buyout')}>
              <Icon name="check" />
              Buy out vehicle
            </button>
          ) : (
            <p>A buyout is possible from {c.buyoutFrom}.</p>
          )}
        </div>
      )}
      {dialog === 'cancel' && <CancelForm c={c} {...formProps} />}
      {dialog === 'buyout' && <BuyoutForm c={c} {...formProps} />}
      {c.swaps && c.swaps.length > 0 && (
        <>
          <h2 className="contracts-subtitle">Vehicle swaps</h2>
          <Swaps rows={c.swaps} />
        </>
      )}
      {c.schedule && (
        <>
          <h2 className="contracts-subtitle">Payment schedule</h2>
          <Schedule rows={c.schedule} />
        </>
      )}
    </>
  );
}

export default function Detail() {
  const { id = '' } = useParams();
  return <ContractView key={id} id={id} />;
}
