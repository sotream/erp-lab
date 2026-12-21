import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  type MouseEvent,
  type ReactNode,
} from 'react';
import { hasRole, useUser } from '@erp/auth';
import { Icon } from '@erp/icons';
import { Badge, Dialog, Facts, useScreenTitle } from '@erp/ui';
import { Link, useLocation, useParams } from 'react-router';
import {
  ApiError,
  FORBIDDEN,
  changeStatus,
  recordMileage,
  recordReturn,
  swapVehicle,
  type Damage,
  type FieldError,
  type Status,
  type Vehicle,
  type VehicleSwap,
} from './api';
import { STATUS_LABEL, TONE, formatKm, formatPrice } from './format';
import { MileageDialog } from './MileageDialog';
import { useReducedMotion } from './motion';
import { ReturnArea, returnOffered, swapOffered } from './ReturnPanel';
import { SwapForm } from './SwapForm';
import {
  isWaiting,
  loadMessage,
  useReturnData,
  useReturnPoll,
  useVehicleLoad,
} from './return-hooks';

type Dlg = 'sell' | 'mileage' | 'return' | 'swap';
const STALE = 'This vehicle changed meanwhile. The current values are shown.';
const SWAP_STALE =
  'This vehicle or the replacement changed meanwhile. The current values are shown.';

type View =
  | { kind: 'loading' }
  | { kind: 'missing' }
  | { kind: 'error' }
  | { kind: 'ok'; v: Vehicle; fresh: boolean };

const MOVES: Record<Status, { to: Status; label: string }[]> = {
  IN_STOCK: [
    { to: 'IN_SERVICE', label: 'Send to service' },
    { to: 'SOLD', label: 'Mark as sold' },
  ],
  IN_SERVICE: [{ to: 'IN_STOCK', label: 'Return to stock' }],
  LEASED: [],
  SOLD: [],
};

const isVehicle = (x: unknown): x is Vehicle => {
  const v = x as Record<string, unknown> | null;
  return (
    typeof v === 'object' &&
    v !== null &&
    ['id', 'vin', 'make', 'model', 'listPrice'].every((k) => typeof v[k] === 'string') &&
    ['year', 'mileageKm', 'version'].every((k) => typeof v[k] === 'number') &&
    typeof v.status === 'string' &&
    v.status in STATUS_LABEL
  );
};

function Back() {
  return (
    <Link className="fleet-link" to="/fleet" viewTransition={!useReducedMotion()}>
      <Icon name="arrow-left" />
      Back to list
    </Link>
  );
}

function Fields({ v, changedTo }: { v: Vehicle; changedTo: Status | null }) {
  const rows: [string, ReactNode][] = [
    ['VIN', v.vin],
    ['Vehicle', `${v.make} ${v.model}`],
    ['Year', String(v.year)],
    ['Mileage', formatKm(v.mileageKm)],
    ['List price', formatPrice(v.listPrice)],
    [
      'Status',
      <Badge
        key={changedTo === v.status ? changedTo : undefined}
        className="fleet-status"
        tone={TONE[v.status]}
        data-status={v.status}
        data-changed={changedTo === v.status ? '' : undefined}
      >
        {STATUS_LABEL[v.status]}
      </Badge>,
    ],
  ];
  return <Facts prefix="fleet" items={rows} />;
}

function headingOf(view: View) {
  const name = view.kind === 'ok' ? `${view.v.make} ${view.v.model}` : null;
  const heading = name ?? (view.kind === 'missing' ? 'Vehicle not found' : 'Vehicle');
  const prefix = { loading: 'Loading: ', error: 'Error: ' }[view.kind as string] ?? '';
  return { name, heading, prefix };
}

function Problem({ view, retry }: { view: View; retry: () => void }) {
  if (view.kind === 'missing')
    return (
      <Message>
        <p>No vehicle has this id.</p>
      </Message>
    );
  if (view.kind !== 'error') return null;
  return (
    <Message alert>
      <p>The vehicle could not be loaded.</p>
      <button className="fleet-button" type="button" onClick={retry}>
        Retry
      </button>
    </Message>
  );
}

/** 400 and 422 name fields; a 422 with only a detail is about the odometer. Anything else is rethrown. */
function fieldErrorsOrThrow(e: unknown): FieldError[] {
  if (!(e instanceof ApiError) || (e.status !== 400 && e.status !== 422)) throw e;
  if (!e.errors.length) return [{ field: 'odometerKm', message: e.message }];
  const mine = e.errors.filter((f) =>
    /^(odometerKm|replacementVehicleId|damages\[\d+]\.(description|amount))$/.test(f.field),
  );
  if (!mine.length) throw e;
  return mine;
}

function dialogOffered(d: Dlg, v: Vehicle | null, canWrite: boolean) {
  if (!v || !canWrite) return false;
  if (d === 'sell') return v.status === 'IN_STOCK';
  if (d === 'mileage') return v.status !== 'SOLD';
  return d === 'swap' ? swapOffered(v, true) : returnOffered(v, true);
}

function DetailView({ id }: { id: string }) {
  const { user } = useUser();
  const canWrite = hasRole(user, 'fleet-manager');
  const seed: unknown = (useLocation().state as { vehicle?: unknown } | null)?.vehicle;
  const [view, setView] = useState<View>(
    isVehicle(seed) && seed.id === id ? { kind: 'ok', v: seed, fresh: false } : { kind: 'loading' },
  );
  const [changedTo, setChangedTo] = useState<Status | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  // The open dialog, the opener's element to give focus back to, and the dialog's own error message (design D4, D6).
  const [dialog, setDialog] = useState<Dlg | null>(null);
  const dialogNow = useRef<Dlg | null>(null);
  const opener = useRef<HTMLElement | null>(null);
  const [dialogMsg, setDialogMsg] = useState<string | null>(null);
  const [doneTick, setDoneTick] = useState(0);
  const doneMsg = useRef('');
  const [swapTick, setSwapTick] = useState(0);
  const [swapped, setSwapped] = useState<{ swap: VehicleSwap; vin: string } | null>(null);
  const failFocus = useRef<string | null>(null);
  const [busy, setBusy] = useState(false);
  const running = useRef(false);
  const [message, setMessage] = useState<string | null>(null);
  const canReadReturn = hasRole(user, 'fleet-manager', 'accountant');

  const { name, heading, prefix } = headingOf(view);
  const { titleRef, focusTitle } = useScreenTitle(`${prefix}${heading} · Fleet`);
  // A changed heading is not announced by screen readers, so the status region says it.
  const announced = view.kind === 'loading' ? 'Loading vehicle…' : (message ?? name ?? '');
  useEffect(() => {
    dialogNow.current = dialog;
  }, [dialog]);
  const openDlg = (d: Dlg, e: MouseEvent<HTMLElement>) => {
    opener.current = e.currentTarget;
    setDialogMsg(null);
    setDialog(d);
  };
  const closeDlg = () => {
    setDialog(null);
    setDialogMsg(null);
  };
  // Success closes the dialog; the heading takes focus and the status says it only after the dialog is gone.
  const finish = (msg: string) => {
    doneMsg.current = msg;
    setDialog(null);
    setDoneTick((n) => n + 1);
  };
  useEffect(() => {
    if (!doneTick) return;
    focusTitle();
    setMessage(doneMsg.current);
  }, [doneTick, focusTitle]);

  const show = useCallback((v: Vehicle, left: Status | null, quiet: boolean) => {
    setChangedTo(null);
    setMessage((m) => loadMessage(left, quiet, m));
    setView({ kind: 'ok', v, fresh: true });
  }, []);
  const loadFailed = useCallback((e: unknown) => {
    setChangedTo(null);
    setView(e instanceof ApiError && e.status === 404 ? { kind: 'missing' } : { kind: 'error' });
  }, []);
  const { load, bump } = useVehicleLoad(id, show, loadFailed);

  useEffect(() => {
    void load();
  }, [load]);

  const v = view.kind === 'ok' ? view.v : null;
  // Every reload and poll: a dialog whose action is no longer offered closes and leaves its message on the page.
  if (dialog && !dialogOffered(dialog, v, canWrite)) {
    setDialog(null);
    setDialogMsg(null);
    if (v) setNotice(dialogMsg ?? STALE);
  }
  const returnId = v?.returnId;
  const waiting = isWaiting(v);
  const pollVehicle = useCallback(() => load(true), [load]);
  const timedOut = useReturnPoll(waiting, pollVehicle);
  const onReturnError = useCallback(() => setNotice('The return could not be loaded.'), []);
  const [ret, setRet] = useReturnData(returnId, canReadReturn, onReturnError);

  async function fail(e: unknown) {
    setChangedTo(null);
    const status = e instanceof ApiError ? e.status : 0;
    // Errors of an open dialog stay in it; the sell dialog has no field, so its button takes focus back.
    const say = dialogNow.current ? setDialogMsg : setNotice;
    if (dialogNow.current === 'sell') failFocus.current = 'fleet-sell-confirm';
    if (status === 409) {
      say(dialogNow.current === 'swap' ? SWAP_STALE : STALE);
      setSwapTick((n) => n + 1);
      await load();
    } else if (status === 403) {
      say(FORBIDDEN);
    } else if (status === 404) {
      setView({ kind: 'missing' });
    } else {
      say('Nothing changed: the request failed. Try again.');
    }
  }

  // One write at a time: later calls are dropped, and responses of reads started before it are ignored.
  async function guarded(run: () => Promise<void>) {
    if (running.current) return;
    running.current = true;
    bump();
    setBusy(true);
    setNotice(null);
    setDialogMsg(null);
    try {
      await run();
    } catch (e) {
      await fail(e);
    } finally {
      running.current = false;
      setBusy(false);
    }
  }

  const act = (run: () => Promise<Vehicle>, done: (next: Vehicle) => string, move = false) =>
    guarded(async () => {
      const next = await run();
      setChangedTo(
        move && view.kind === 'ok' && next.status !== view.v.status ? next.status : null,
      );
      setView({ kind: 'ok', v: next, fresh: true });
      if (dialogNow.current) finish(done(next));
      else setMessage(done(next));
    });

  /** Resolves to the server's field errors (400, 422) so the form can mark them; other failures show a notice. */
  const sendReturn = async (v: Vehicle, odometerKm: number, damages: Damage[]) => {
    let fields: FieldError[] | null = null;
    await guarded(async () => {
      try {
        const r = await recordReturn(v.id, v.version, odometerKm, damages);
        bump();
        setRet(r);
        finish('Return recorded');
        setView({ kind: 'ok', v: { ...v, returnId: r.id }, fresh: true });
        await load(true);
      } catch (e) {
        fields = fieldErrorsOrThrow(e);
      }
    });
    return fields;
  };

  /** Resolves to the server's field errors (400, 422) so the form can mark them; other failures show in the dialog. */
  const sendSwap = async (v: Vehicle, to: Vehicle, odometerKm: number, damages: Damage[]) => {
    let fields: FieldError[] | null = null;
    await guarded(async () => {
      try {
        const swap = await swapVehicle(v.id, v.version, to.id, odometerKm, damages);
        bump();
        setSwapped({ swap, vin: to.vin });
        finish('Vehicle swapped');
        await load(true);
      } catch (e) {
        fields = fieldErrorsOrThrow(e);
      }
    });
    return fields;
  };

  const locked = busy || (view.kind === 'ok' && !view.fresh);
  const sell = (v: Vehicle) =>
    act(
      () => changeStatus(v.id, 'SOLD', v.version),
      () => 'Vehicle sold',
      true,
    );
  const move = (v: Vehicle, to: Status) =>
    act(
      () => changeStatus(v.id, to, v.version),
      (next) => `Status changed to ${STATUS_LABEL[next.status]}`,
      true,
    );
  /** Resolves to the server's message for the reading (422); other failures show in the dialog. */
  const sendMileage = async (v: Vehicle, km: number) => {
    let msg: string | null = null;
    await guarded(async () => {
      try {
        const next = await recordMileage(v.id, km, v.version);
        setChangedTo(null);
        setView({ kind: 'ok', v: next, fresh: true });
        finish('Mileage recorded');
      } catch (e) {
        if (!(e instanceof ApiError && e.status === 422)) throw e;
        msg = e.message;
      }
    });
    return msg;
  };
  const dialogProps = { returnFocusTo: opener, focusFallback: focusTitle, onClose: closeDlg };
  const alert = dialogMsg ?? undefined;
  // After a failed request the sell dialog's button is enabled again; only then can it take focus.
  useLayoutEffect(() => {
    if (!busy && failFocus.current) {
      document.getElementById(failFocus.current)?.focus();
      failFocus.current = null;
    }
  }, [busy]);

  return (
    <section className="fleet-page">
      <div className="fleet-bar">
        <h1 ref={titleRef} className="fleet-title">
          {heading}
        </h1>
        <p className="visually-hidden" role="status">
          {announced}
        </p>
        {(v || view.kind === 'missing') && <Back />}
      </div>
      <Problem view={view} retry={() => void load()} />
      {notice && (
        <p className="fleet-error fleet-error-box" role="alert">
          {notice}
        </p>
      )}
      {v && (
        <div className="fleet-panel fleet-detail" style={{ viewTransitionName: `vehicle-${v.id}` }}>
          <Fields v={v} changedTo={changedTo} />
          {v.soldOn && <p>Sold on {v.soldOn} (buyout)</p>}
          {canWrite && (
            <div className="fleet-actions">
              {MOVES[v.status].map((m) => (
                <button
                  key={m.to}
                  className={m.to === 'SOLD' ? 'fleet-button' : 'fleet-button fleet-button-primary'}
                  type="button"
                  disabled={locked}
                  onClick={(e) => (m.to === 'SOLD' ? openDlg('sell', e) : void move(v, m.to))}
                >
                  {m.label}
                </button>
              ))}
              {v.status !== 'SOLD' && (
                <button
                  className="fleet-button"
                  type="button"
                  disabled={locked}
                  onClick={(e) => openDlg('mileage', e)}
                >
                  Record mileage
                </button>
              )}
            </div>
          )}
          <ReturnArea
            v={v}
            canWrite={canWrite}
            canRead={canReadReturn}
            ret={ret}
            timedOut={timedOut}
            refresh={() => void load()}
            locked={locked}
            send={(km, damages) => sendReturn(v, km, damages)}
            open={dialog === 'return'}
            onOpen={(e) => openDlg('return', e)}
            onSwap={(e) => openDlg('swap', e)}
            alert={alert}
            {...dialogProps}
          />
        </div>
      )}
      {swapped && (
        <section className="fleet-panel fleet-return" aria-labelledby="fleet-swap-heading">
          <h2 id="fleet-swap-heading">Swap</h2>
          <p>
            Vehicle swapped. The contract now uses{' '}
            <Link className="fleet-link" to={`/fleet/${swapped.swap.newVehicleId}`}>
              {swapped.vin}
            </Link>
            .
          </p>
          <Facts
            prefix="fleet-swap"
            items={[
              ['Swap date', swapped.swap.swapDate],
              ['Odometer', formatKm(swapped.swap.odometerKm)],
              ['Driven', formatKm(swapped.swap.kmDriven)],
              ['Damages total', `${swapped.swap.damagesTotal} EUR`],
            ]}
          />
        </section>
      )}
      {v && dialog === 'swap' && (
        <SwapForm
          leaseListPrice={v.leaseListPrice ?? ''}
          mileageKm={v.mileageKm}
          locked={locked}
          alert={alert}
          reloadTick={swapTick}
          send={(to, km, damages) => sendSwap(v, to, km, damages)}
          {...dialogProps}
        />
      )}
      {v && dialog === 'mileage' && (
        <MileageDialog
          mileageKm={v.mileageKm}
          alert={alert}
          send={(km) => sendMileage(v, km)}
          {...dialogProps}
        />
      )}
      {v && dialog === 'sell' && (
        <Dialog
          title="Mark this vehicle as sold?"
          busy={busy}
          alert={alert}
          {...dialogProps}
          actions={
            <>
              <button className="fleet-button" type="button" disabled={busy} onClick={closeDlg}>
                Cancel
              </button>
              <button
                id="fleet-sell-confirm"
                className="fleet-button fleet-button-primary"
                type="button"
                disabled={busy}
                onClick={() => void sell(v)}
              >
                Confirm
              </button>
            </>
          }
        >
          <p>This cannot be undone. A sold vehicle stays sold.</p>
        </Dialog>
      )}
    </section>
  );
}

function Message({ children, alert }: { children: React.ReactNode; alert?: boolean }) {
  return (
    <div className="fleet-panel fleet-message" role={alert ? 'alert' : undefined}>
      {children}
    </div>
  );
}

export default function Detail() {
  const { id = '' } = useParams();
  return <DetailView key={id} id={id} />;
}
