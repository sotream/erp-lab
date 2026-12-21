import { useCallback, useEffect, useRef, useState, type MouseEvent, type RefObject } from 'react';
import { hasRole, useUser } from '@erp/auth';
import { Icon } from '@erp/icons';
import { Badge, Dialog, Facts, useScreenTitle } from '@erp/ui';
import { Link, useParams } from 'react-router';
import {
  ApiError,
  decideApplication,
  getApplication,
  getCustomer,
  type Customer,
  type FullApplication,
} from './api';
import { STATUS_LABEL, TONE, displayName, formatDateTime, loadPrefix } from './format';

type View =
  | { kind: 'loading' }
  | { kind: 'missing' }
  | { kind: 'error' }
  | { kind: 'ok'; a: FullApplication; c: Customer };

const STALE = 'This application was changed by someone else. It has been reloaded.';

type FormProps = {
  a: FullApplication;
  alert?: string;
  onDone: (a: FullApplication) => void;
  onStale: () => void;
  onMissing: () => void;
  onAttempt: () => void;
  onAlert: (message: string) => void;
  onClose: () => void;
  returnFocusTo: RefObject<HTMLElement | null>;
  focusFallback: () => void;
};

function DecisionForm({
  a,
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

  // A disabled button loses focus, so after a failed request it goes back to the button that sent.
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
      focusId.current = 'customers-reason';
    } else
      onAlert(
        status === 403
          ? 'You are not allowed to decide this application.'
          : 'The decision was not saved. Try again.',
      );
  }

  async function decide(decision: 'APPROVED' | 'REJECTED') {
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
    focusId.current = decision === 'APPROVED' ? 'customers-approve' : 'customers-reject';
    try {
      onDone(await decideApplication(a.id, { decision, reason: text, version: a.version }));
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
      title="Decide application"
      onClose={onClose}
      returnFocusTo={returnFocusTo}
      focusFallback={focusFallback}
      busy={busy}
      dirty={reason !== ''}
      alert={alert}
      actions={
        <>
          <button className="customers-button" type="button" disabled={busy} onClick={onClose}>
            Cancel
          </button>
          <button
            id="customers-reject"
            className="customers-button"
            type="button"
            disabled={busy}
            onClick={() => void decide('REJECTED')}
          >
            <Icon name="x" />
            Reject
          </button>
          <button
            id="customers-approve"
            className="customers-button customers-button-primary"
            type="button"
            disabled={busy}
            onClick={() => void decide('APPROVED')}
          >
            <Icon name="check" />
            Approve
          </button>
        </>
      }
    >
      {/* No form and no submit button: Enter in "Reason" sends nothing. */}
      <div className="customers-form">
        <div className="customers-field">
          <label htmlFor="customers-reason">Reason</label>
          <input
            ref={input}
            id="customers-reason"
            className="customers-control"
            maxLength={500}
            autoComplete="off"
            value={reason}
            aria-invalid={error ? true : undefined}
            aria-describedby={error ? 'customers-reason-error' : undefined}
            onChange={(e) => setReason(e.target.value)}
          />
          <p className="customers-error" id="customers-reason-error">
            {error}
          </p>
        </div>
      </div>
    </Dialog>
  );
}

function ApplicationView({ id }: { id: string }) {
  const { user } = useUser();
  const canDecide = hasRole(user, 'credit-officer');
  const [view, setView] = useState<View>({ kind: 'loading' });
  const [pageAlert, setPageAlert] = useState('');
  // The open decision dialog, its opener and its own message (design D4, D6).
  const [dialog, setDialog] = useState(false);
  const [dialogMsg, setDialogMsg] = useState('');
  const [done, setDone] = useState(false);
  const opener = useRef<HTMLElement | null>(null);
  const latest = useRef({ dialog, dialogMsg, canDecide });
  useEffect(() => {
    latest.current = { dialog, dialogMsg, canDecide };
  });
  const fail = useCallback((kind: 'missing' | 'error') => {
    setPageAlert('');
    setDialog(false);
    setDialogMsg('');
    setView({ kind });
  }, []);
  // A reload keeps the current view on screen, so the decision form (and its 409 notice) is not remounted.
  const load = useCallback(
    () =>
      getApplication(id)
        .then(async (a) => ({ a, c: await getCustomer(a.customerId) }))
        .then(
          ({ a, c }) => {
            setView({ kind: 'ok', a, c });
            // A dialog whose action is no longer offered closes and leaves its message on the page.
            const l = latest.current;
            if (l.dialog && !(l.canDecide && a.status === 'IN_REVIEW')) {
              setPageAlert(l.dialogMsg || STALE);
              setDialog(false);
              setDialogMsg('');
            }
          },
          (e: unknown) => fail(e instanceof ApiError && e.status === 404 ? 'missing' : 'error'),
        ),
    [id, fail],
  );

  useEffect(() => {
    void load();
  }, [load]);

  const prefix = loadPrefix(view.kind !== 'loading', view.kind === 'error');
  const heading = view.kind === 'missing' ? 'Application not found' : 'Application';
  const { titleRef, focusTitle } = useScreenTitle(`${prefix}${heading} · Customers`);
  useEffect(() => {
    if (done) focusTitle(); // the opener is gone, so focus would drop to the body
  }, [done, focusTitle]);
  // The status in the heading changes after loading and after a decision; the status region says it.
  const announced =
    view.kind === 'loading'
      ? 'Loading application…'
      : view.kind === 'ok'
        ? `Application ${STATUS_LABEL[view.a.status]}`
        : '';
  const a = view.kind === 'ok' ? view.a : null;

  return (
    <section className="customers-page">
      <div className="customers-bar">
        <h1 ref={titleRef} className="customers-title">
          {heading}
        </h1>
        <p className="visually-hidden" role="status">
          {announced}
        </p>
        {(view.kind === 'ok' || view.kind === 'missing') && (
          <div className="customers-bar-tools">
            {a && a.status === 'APPROVED' && hasRole(user, 'sales') && (
              // A plain anchor: the remotes stay independent and the shell router picks it up.
              <a
                className="customers-button customers-button-primary"
                href={`/contracts/new?applicationId=${encodeURIComponent(a.id)}`}
              >
                <Icon name="document" />
                Prepare contract
              </a>
            )}
            <Link className="customers-link" to="/customers/applications">
              <Icon name="arrow-left" />
              Back to applications
            </Link>
          </div>
        )}
      </div>
      {view.kind === 'missing' && (
        <div className="customers-panel customers-message">
          <p>No application has this id.</p>
        </div>
      )}
      {view.kind === 'error' && (
        <div className="customers-panel customers-message" role="alert">
          <p>The application could not be loaded.</p>
          <button
            className="customers-button"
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
      {view.kind === 'ok' && (
        <Loaded
          a={view.a}
          c={view.c}
          pageAlert={pageAlert}
          canDecide={canDecide}
          dialog={dialog}
          onOpen={(e) => {
            opener.current = e.currentTarget;
            setDialogMsg('');
            setPageAlert('');
            setDialog(true);
          }}
          formProps={{
            alert: dialogMsg || undefined,
            onDone: (next) => {
              setPageAlert('');
              setDialog(false);
              setDialogMsg('');
              setView({ kind: 'ok', a: next, c: view.c });
              setDone(true);
            },
            onAttempt: () => {
              setPageAlert('');
              setDialogMsg('');
            },
            // A late answer after the dialog closed goes to the page.
            onAlert: (m: string) => (latest.current.dialog ? setDialogMsg(m) : setPageAlert(m)),
            onMissing: () => fail('missing'),
            onStale: () => {
              if (latest.current.dialog) setDialogMsg(STALE);
              else setPageAlert(STALE);
              void load();
            },
            onClose: () => {
              setDialog(false);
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
  a,
  c,
  pageAlert,
  canDecide,
  dialog,
  onOpen,
  formProps,
}: {
  a: FullApplication;
  c: Customer;
  pageAlert: string;
  canDecide: boolean;
  dialog: boolean;
  onOpen: (e: MouseEvent<HTMLElement>) => void;
  formProps: Omit<FormProps, 'a'>;
}) {
  const v = a.vehicle;
  const d = a.decision;
  return (
    <>
      {pageAlert && (
        <p className="customers-error customers-error-box" role="alert">
          {pageAlert}
        </p>
      )}
      <div className="customers-panel">
        <Facts
          prefix="customers"
          items={[
            [
              'Status',
              <Badge key="s" tone={TONE[a.status]} data-status={a.status}>
                {STATUS_LABEL[a.status]}
              </Badge>,
            ],
            [
              'Customer',
              <Link key="c" className="customers-link" to={`/customers/${c.id}`}>
                {displayName(c)}
              </Link>,
            ],
            ['Vehicle', `${v.make} ${v.model}`],
            ['VIN', v.vin],
            ['List price', v.listPrice],
            ['Term (months)', a.termMonths],
            ['Down payment', a.downPayment],
            ['Monthly income', a.monthlyIncome],
            ['Monthly obligations', a.monthlyObligations],
            ['Monthly estimate', a.paymentEstimate],
            ['Score', a.score],
          ]}
        />
      </div>
      <h2 className="customers-subtitle">Reasons</h2>
      <div className="customers-panel">
        <ul className="customers-reasons">
          {a.reasons.map((r) => (
            <li key={r}>{r}</li>
          ))}
        </ul>
      </div>
      {d && (
        <>
          <h2 className="customers-subtitle">Decision</h2>
          <div className="customers-panel">
            <Facts
              prefix="customers"
              items={[
                ['Reason', d.reason],
                ['Decided by', d.decidedBy],
                [
                  'Decided at',
                  <time key="t" dateTime={d.decidedAt}>
                    {formatDateTime(d.decidedAt)}
                  </time>,
                ],
              ]}
            />
          </div>
        </>
      )}
      {a.status === 'IN_REVIEW' && canDecide && (
        <div className="customers-panel">
          <button className="customers-button" type="button" onClick={onOpen}>
            <Icon name="check" />
            Decide
          </button>
        </div>
      )}
      {dialog && <DecisionForm a={a} {...formProps} />}
    </>
  );
}

export default function ApplicationDetail() {
  const { id = '' } = useParams();
  return <ApplicationView key={id} id={id} />;
}
