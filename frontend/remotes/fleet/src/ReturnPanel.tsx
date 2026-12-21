import { Facts } from '@erp/ui';
import type { MouseEvent, ReactNode, RefObject } from 'react';
import type { Damage, FieldError, Vehicle, VehicleReturn } from './api';
import { formatKm, todayBerlin } from './format';
import { ReturnForm } from './ReturnForm';

export const WAITING = 'Return recorded. Waiting for the final invoice and the contract to close.';

/** `ret` is null for users who may not read the return: they see only the waiting text. */
function ReturnPanel({
  ret,
  timedOut,
  refresh,
}: {
  ret: VehicleReturn | null;
  timedOut: boolean;
  refresh: () => void;
}) {
  const facts: [string, ReactNode][] = ret
    ? [
        ['Return date', ret.returnDate],
        ['Odometer', formatKm(ret.odometerKm)],
        ['Driven', formatKm(ret.kmDriven)],
        ['Damages total', `${ret.damagesTotal} EUR`],
      ]
    : [];
  return (
    <section className="fleet-return" aria-labelledby="fleet-return-heading">
      <h2 id="fleet-return-heading">Return</h2>
      <p>{WAITING}</p>
      {timedOut && (
        <button className="fleet-button" type="button" onClick={refresh}>
          Refresh
        </button>
      )}
      {ret && (
        <>
          <Facts prefix="fleet" items={facts} />
          {ret.damages.length === 0 ? (
            <p>No damages recorded</p>
          ) : (
            <table className="fleet-table">
              <caption className="visually-hidden">Damages</caption>
              <thead>
                <tr>
                  <th scope="col">Description</th>
                  <th scope="col" className="fleet-num">
                    Amount (EUR)
                  </th>
                </tr>
              </thead>
              <tbody>
                {ret.damages.map((d, i) => (
                  <tr key={i}>
                    <td>{d.description}</td>
                    <td className="fleet-num">{d.amount}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </>
      )}
    </section>
  );
}

const notStarted = (v: Vehicle) => !!v.leaseStartDate && todayBerlin() < v.leaseStartDate;

/** "Record return" is offered to a fleet manager for a leased vehicle without a return, once its lease has started. */
export const returnOffered = (v: Vehicle, canWrite: boolean) =>
  canWrite && v.status === 'LEASED' && !v.returnId && !notStarted(v);

/** "Swap vehicle" follows the return rule but needs a lease start date (a legacy lease without one cannot swap). */
export const swapOffered = (v: Vehicle, canWrite: boolean) =>
  returnOffered(v, canWrite) && !!v.leaseStartDate;

/** Panel of a recorded return, or what a fleet manager can do about a leased vehicle without one. */
export function ReturnArea({
  v,
  canWrite,
  canRead,
  ret,
  timedOut,
  refresh,
  locked,
  send,
  open,
  onOpen,
  onSwap,
  onClose,
  alert,
  returnFocusTo,
  focusFallback,
}: {
  v: Vehicle;
  canWrite: boolean;
  canRead: boolean;
  ret: VehicleReturn | null;
  timedOut: boolean;
  refresh: () => void;
  locked: boolean;
  send: (odometerKm: number, damages: Damage[]) => Promise<FieldError[] | null>;
  open: boolean;
  onOpen: (e: MouseEvent<HTMLElement>) => void;
  onSwap: (e: MouseEvent<HTMLElement>) => void;
  onClose: () => void;
  alert?: string;
  returnFocusTo: RefObject<HTMLElement | null>;
  focusFallback: () => void;
}) {
  if (v.returnId)
    return <ReturnPanel ret={canRead ? ret : null} timedOut={timedOut} refresh={refresh} />;
  if (!canWrite || v.status !== 'LEASED') return null;
  return (
    <>
      <section className="fleet-return" aria-labelledby="fleet-return-heading">
        <h2 id="fleet-return-heading">Return</h2>
        {notStarted(v) ? (
          <p>A return is possible from {v.leaseStartDate}</p>
        ) : (
          <div className="fleet-actions">
            <button
              className="fleet-button fleet-button-primary"
              type="button"
              disabled={locked}
              onClick={onOpen}
            >
              Record return
            </button>
            {swapOffered(v, true) && (
              <button className="fleet-button" type="button" disabled={locked} onClick={onSwap}>
                Swap vehicle
              </button>
            )}
          </div>
        )}
      </section>
      {open && (
        <ReturnForm
          mileageKm={v.mileageKm}
          locked={locked}
          alert={alert}
          send={send}
          onClose={onClose}
          returnFocusTo={returnFocusTo}
          focusFallback={focusFallback}
        />
      )}
    </>
  );
}
