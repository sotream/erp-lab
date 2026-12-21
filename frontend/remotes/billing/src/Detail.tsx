import { hasRole, useUser } from '@erp/auth';
import { useCallback, useEffect, useRef, useState, type MouseEvent } from 'react';
import { Icon } from '@erp/icons';
import { Badge, Facts, TableRegion, useScreenTitle } from '@erp/ui';
import { Link, useParams } from 'react-router';
import { ApiError, getInvoice, type Buyout, type Invoice } from './api';
import WaiverForm from './WaiverForm';
import CreditNoteForm from './CreditNoteForm';
import PaymentForm from './PaymentForm';
import { KIND_LABEL, STATUS_LABEL, TONE, cents, dateBerlin, formatKm } from './format';

type View =
  { kind: 'loading' } | { kind: 'missing' } | { kind: 'error' } | { kind: 'ok'; i: Invoice };

function Lines({
  caption,
  heads,
  empty,
  children,
}: {
  caption: string;
  heads: string[];
  empty: string;
  children: React.ReactNode[];
}) {
  return (
    <>
      <h2 className="billing-subtitle">{caption}</h2>
      {children.length === 0 ? (
        <div className="billing-panel billing-message">
          <p>{empty}</p>
        </div>
      ) : (
        <TableRegion prefix="billing" caption={caption}>
          <thead>
            <tr>
              {heads.map((h, n) => (
                <th
                  key={h}
                  scope="col"
                  className={n === heads.length - 1 ? 'billing-num' : undefined}
                >
                  {h}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>{children}</tbody>
        </TableRegion>
      )}
    </>
  );
}

function DamageLines({ damages }: { damages: { description: string; amount: string }[] }) {
  return (
    <Lines caption="Damages" heads={['Description', 'Amount']} empty="No damages recorded">
      {damages.map((d, n) => (
        <tr key={n}>
          <td>{d.description}</td>
          <td className="billing-num">{d.amount}</td>
        </tr>
      ))}
    </Lines>
  );
}

function Swap({ w }: { w: NonNullable<Invoice['swap']> }) {
  return (
    <>
      <h2 className="billing-subtitle">Swap</h2>
      <div className="billing-panel">
        <Facts
          prefix="billing"
          items={[
            ['Swap date', w.swapDate],
            ['Months of use', w.monthsOfUse],
            ['Km per year', formatKm(w.kmPerYear)],
            ['Km allowance', formatKm(w.kmAllowance)],
            ['Km driven', formatKm(w.kmDriven)],
            ...(w.kmExcessBilled > 0
              ? ([['Excess km billed before', formatKm(w.kmExcessBilled)]] as [
                  string,
                  React.ReactNode,
                ][])
              : []),
            ['Excess km', formatKm(w.kmExcess)],
            ['Rate per km', w.ratePerKm],
            ['Excess mileage charge', w.excessCharge],
          ]}
        />
      </div>
      <DamageLines damages={w.damages} />
    </>
  );
}

function Return({ f }: { f: NonNullable<Invoice['final']> }) {
  return (
    <>
      <h2 className="billing-subtitle">Return</h2>
      <div className="billing-panel">
        <Facts
          prefix="billing"
          items={[
            ['Return date', f.returnDate],
            ['Months of use', f.monthsOfUse],
            ['Km per year', formatKm(f.kmPerYear)],
            ['Km allowance', formatKm(f.kmAllowance)],
            ['Km driven', formatKm(f.kmDriven)],
            ...(f.kmExcessBilled === undefined
              ? []
              : ([['Excess km billed at swaps', formatKm(f.kmExcessBilled)]] as [
                  string,
                  React.ReactNode,
                ][])),
            ['Excess km', formatKm(f.kmExcess)],
            ['Rate per km', f.ratePerKm],
            ['Excess mileage charge', f.excessCharge],
            ['Damages total', f.damagesTotal],
            ...(f.lateReturn
              ? ([
                  ['Contract end', f.lateReturn.contractEnd],
                  ['Days late', f.lateReturn.daysLate],
                  ['Monthly payment', f.lateReturn.monthlyPayment],
                  ['Late-return rent', f.lateReturn.charge],
                ] as [string, React.ReactNode][])
              : []),
            ...(f.earlyTermination
              ? ([
                  ['Installments voided', f.earlyTermination.installmentsVoided],
                  ['Remaining principal', f.earlyTermination.remainingPrincipal],
                  ['Early termination penalty (3 %)', f.earlyTermination.penalty],
                ] as [string, React.ReactNode][])
              : []),
          ]}
        />
      </div>
      <DamageLines damages={f.damages} />
    </>
  );
}

const KIND_TITLE = { FINAL: 'Final invoice', SWAP: 'Swap invoice', BUYOUT: 'Buyout invoice' };
const installmentLabel = (i: Invoice) =>
  KIND_TITLE[i.kind as keyof typeof KIND_TITLE] ?? `${i.installment} of ${i.installments}`;

function BuyoutSection({ b }: { b: Buyout }) {
  const items = (
    [
      ['Buyout date', b.buyoutDate],
      ['Residual value', b.residualValue],
      ['Installments voided', b.installmentsVoided],
      ['Remaining principal', b.remainingPrincipal],
      ['Contract end', b.contractEnd],
      ['Days late', b.daysLate],
      ['Monthly payment', b.monthlyPayment],
      ['Late-use rent', b.lateUseCharge],
    ] as [string, React.ReactNode][]
  ).filter(([, v]) => v !== undefined && v !== null);
  return (
    <>
      <h2 className="billing-subtitle">Buyout</h2>
      <div className="billing-panel">
        <Facts prefix="billing" items={items} />
        <p>Unpaid invoices of this contract stay payable.</p>
      </div>
    </>
  );
}

function Loaded({ i, openers }: { i: Invoice; openers: React.ReactNode }) {
  const notes = i.creditNotes ?? [];
  const withReason = notes.some((n) => n.reason);
  const feesOnly = i.status === 'OVERDUE' && cents(i.paid) >= cents(i.amount);
  return (
    <>
      <h2 className="billing-subtitle">Details</h2>
      <div className="billing-panel">
        <Facts
          prefix="billing"
          items={[
            ['Customer', i.customerName],
            ['Installment', installmentLabel(i)],
            [
              'Status',
              <Badge key="status" tone={TONE[i.status]} data-status={i.status}>
                {STATUS_LABEL[i.status]}
              </Badge>,
            ],
            ['Issue date', i.issueDate],
            ['Due date', i.dueDate],
            ['Issued on', i.issuedOn ?? '–'],
            ['Invoice amount', i.amount],
            ['Late fees', i.waiver ? `${i.lateFees}, waived ${i.waiver.amount}` : i.lateFees],
            ['Amount paid', i.paid],
            ['Outstanding', i.outstanding],
            ...(cents(i.credited ?? '0') > 0n
              ? ([['Credited', i.credited]] as [string, string][])
              : []),
            ...(cents(i.creditBalance ?? '0') > 0n
              ? ([['Contract credit balance', i.creditBalance]] as [string, string][])
              : []),
          ]}
        />
        {feesOnly && <p>Invoice amount paid, late fees of {i.lateFees} still open</p>}
        <Link className="billing-link" to={`/contracts/${i.contractId}`}>
          Contract
        </Link>
      </div>
      {i.kind === 'FINAL' && i.final && <Return f={i.final} />}
      {i.kind === 'SWAP' && i.swap && <Swap w={i.swap} />}
      {i.kind === 'BUYOUT' && i.buyout && <BuyoutSection b={i.buyout} />}
      {openers}
      {i.waiver && (
        <>
          <h2 className="billing-subtitle">Late fees waived</h2>
          <div className="billing-panel">
            <Facts
              prefix="billing"
              items={[
                ['Amount', i.waiver.amount],
                ['Waived by', i.waiver.waivedBy],
                ['Waived on', dateBerlin(i.waiver.waivedAt)],
                ...(i.waiver.reason ? ([['Reason', i.waiver.reason]] as [string, string][]) : []),
              ]}
            />
          </div>
        </>
      )}
      {(i.kind === 'FINAL' || i.kind === 'BUYOUT') && i.amount === '0.00' && (
        <div className="billing-panel billing-message">
          <p>Nothing to pay</p>
        </div>
      )}
      {notes.length > 0 && (
        <Lines
          caption="Credit notes"
          heads={['Date', 'Issued by', ...(withReason ? ['Reason'] : []), 'Amount']}
          empty=""
        >
          {notes.map((n, k) => (
            <tr key={`${n.issuedAt}${k}`}>
              <td>{dateBerlin(n.issuedAt)}</td>
              <td>{n.issuedBy}</td>
              {withReason && <td>{n.reason}</td>}
              <td className="billing-num">{n.amount}</td>
            </tr>
          ))}
        </Lines>
      )}
      <Lines caption="Payments" heads={['Date', 'Amount', 'Recorded by']} empty="No payments yet">
        {(i.payments ?? []).map((p, n) => (
          <tr key={`${p.recordedAt}${n}`}>
            <td>{p.paidOn}</td>
            <td className="billing-num">{p.amount}</td>
            <td>{p.source === 'CREDIT' ? 'Credit balance' : p.recordedBy}</td>
          </tr>
        ))}
      </Lines>
      <Lines caption="Late fees" heads={['Date', 'Kind', 'Amount']} empty="No late fees">
        {(i.fees ?? []).map((f) => (
          <tr key={`${f.feeDate}${f.kind}`}>
            <td>{f.feeDate}</td>
            <td>{KIND_LABEL[f.kind]}</td>
            <td className="billing-num">{f.amount}</td>
          </tr>
        ))}
      </Lines>
    </>
  );
}

type Dlg = 'payment' | 'waiver' | 'credit';
const STALE = 'This invoice was changed by someone else. It has been reloaded.';

function offered(d: Dlg, i: Invoice, accountant: boolean) {
  if (!accountant) return false;
  const open = ['ISSUED', 'OVERDUE'].includes(i.status);
  if (d === 'payment') return open;
  if (d === 'waiver') return i.status === 'OVERDUE' && cents(i.lateFees) > 0n && !i.waiver;
  return i.status === 'PAID' && cents(i.creditable ?? '0') > 0n;
}

const DONE: Record<Dlg, string> = {
  payment: 'Payment recorded',
  waiver: 'Late fees waived',
  credit: 'Credit note issued',
};

function InvoiceView({ id }: { id: string }) {
  const { user } = useUser();
  const accountant = hasRole(user, 'accountant');
  const [view, setView] = useState<View>({ kind: 'loading' });
  const [note, setNote] = useState('');
  const [pageAlert, setPageAlert] = useState('');
  // The open dialog, the opener to give focus back to, and the dialog's own message (design D4, D6).
  const [dialog, setDialog] = useState<Dlg | null>(null);
  const opener = useRef<HTMLElement | null>(null);
  const [dialogMsg, setDialogMsg] = useState('');
  const [tick, setTick] = useState(0); // counts the successes that move focus to the heading
  // What a reload needs to know about the open dialog; updated after each commit.
  const latest = useRef({ dialog, dialogMsg, accountant });
  useEffect(() => {
    latest.current = { dialog, dialogMsg, accountant };
  });

  // Every load and every submit takes a generation; an answer from an older one is dropped.
  const gen = useRef(0);
  const fail = (kind: 'missing' | 'error') => {
    setPageAlert('');
    setDialog(null);
    setDialogMsg('');
    setView({ kind });
  };

  const load = useCallback(() => {
    const g = ++gen.current;
    return getInvoice(id).then(
      (i) => {
        if (g !== gen.current) return;
        setView({ kind: 'ok', i });
        // A dialog whose action is no longer offered closes and leaves its message on the page.
        const l = latest.current;
        if (l.dialog && !offered(l.dialog, i, l.accountant)) {
          setPageAlert(l.dialogMsg || STALE);
          setDialog(null);
          setDialogMsg('');
        }
      },
      (e: unknown) => {
        if (g === gen.current)
          fail(e instanceof ApiError && e.status === 404 ? 'missing' : 'error');
      },
    );
  }, [id]);

  useEffect(() => {
    void load();
  }, [load]);

  const name = view.kind === 'missing' ? 'Invoice not found' : 'Invoice';
  const prefix = { loading: 'Loading: ', error: 'Error: ' }[view.kind as string] ?? '';
  const { titleRef, focusTitle } = useScreenTitle(`${prefix}${name} · Billing`);
  // After the dialog's cleanup has given focus back to the opener, the heading takes it.
  useEffect(() => {
    if (tick) focusTitle();
  }, [tick, focusTitle]);

  const i = view.kind === 'ok' ? view.i : null;
  const openDlg = (d: Dlg, e: MouseEvent<HTMLElement>) => {
    opener.current = e.currentTarget;
    setDialogMsg('');
    setPageAlert('');
    setDialog(d);
  };
  const close = () => {
    setDialog(null);
    setDialogMsg('');
  };
  const handlers = {
    onAlert: (m: string) => {
      setNote('');
      setPageAlert('');
      // A late answer after a reload closed the dialog goes to the page.
      if (latest.current.dialog) setDialogMsg(m);
      else if (m) setPageAlert(m);
    },
    onStale: () => {
      if (latest.current.dialog) setDialogMsg(STALE);
      else setPageAlert(STALE);
      void load();
    },
    onMissing: () => fail('missing'),
    begin: () => {
      const g = ++gen.current;
      return () => g === gen.current;
    },
    onDone: (next: Invoice) => {
      setNote(DONE[dialog ?? 'payment']);
      setView({ kind: 'ok', i: next });
      close();
      setTick((t) => t + 1);
    },
    onClose: close,
    returnFocusTo: opener,
    focusFallback: focusTitle,
    alert: dialogMsg || undefined,
  };

  const any =
    i && (['payment', 'waiver', 'credit'] as const).some((d) => offered(d, i, accountant));
  const openers = i && any && (
    <div className="billing-openers">
      {offered('payment', i, accountant) && (
        <button className="billing-button" type="button" onClick={(e) => openDlg('payment', e)}>
          <Icon name="check" />
          Record payment
        </button>
      )}
      {offered('waiver', i, accountant) && (
        <button className="billing-button" type="button" onClick={(e) => openDlg('waiver', e)}>
          <Icon name="x" />
          Waive late fees
        </button>
      )}
      {offered('credit', i, accountant) && (
        <button className="billing-button" type="button" onClick={(e) => openDlg('credit', e)}>
          <Icon name="check" />
          Issue credit note
        </button>
      )}
    </div>
  );

  return (
    <section className="billing-page">
      <div className="billing-bar">
        <h1 ref={titleRef} className="billing-title">
          {name}
        </h1>
        {(view.kind === 'ok' || view.kind === 'missing') && (
          <Link className="billing-link" to="/billing">
            <Icon name="arrow-left" />
            Back to invoices
          </Link>
        )}
        <p className="visually-hidden" role="status">
          {view.kind === 'loading' ? 'Loading invoice…' : note}
        </p>
      </div>
      {view.kind === 'missing' && (
        <div className="billing-panel billing-message">
          <p>No invoice has this id.</p>
        </div>
      )}
      {view.kind === 'error' && (
        <div className="billing-panel billing-message" role="alert">
          <p>The invoice could not be loaded.</p>
          <button
            className="billing-button"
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
      {pageAlert && (
        <p className="billing-error billing-error-box" role="alert">
          {pageAlert}
        </p>
      )}
      {i && <Loaded i={i} openers={openers} />}
      {i && dialog === 'payment' && <PaymentForm i={i} {...handlers} />}
      {i && dialog === 'waiver' && <WaiverForm i={i} {...handlers} />}
      {i && dialog === 'credit' && <CreditNoteForm i={i} {...handlers} />}
    </section>
  );
}

export default function Detail() {
  const { id = '' } = useParams();
  return <InvoiceView key={id} id={id} />;
}
