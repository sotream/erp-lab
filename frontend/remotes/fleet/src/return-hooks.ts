import { useCallback, useEffect, useRef, useState } from 'react';
import { getReturn, getVehicle, type Status, type Vehicle, type VehicleReturn } from './api';

export const isWaiting = (v: Vehicle | null) => v?.status === 'LEASED' && !!v.returnId;

/** `left` is where a returned vehicle went. A poll keeps the current message unless the vehicle left; any other load clears it. */
export const loadMessage = (left: Status | null, quiet: boolean, current: string | null) => {
  if (left) return left === 'IN_STOCK' ? 'Vehicle back in stock' : 'Vehicle sent to service';
  return quiet ? current : null;
};

/**
 * Reads the vehicle. `bump` (called on every write, and on unmount) drops the reads started before it.
 * `quiet` is the poll: its failures are ignored, the next tick tries again.
 */
export function useVehicleLoad(
  id: string,
  show: (v: Vehicle, left: Status | null, quiet: boolean) => void,
  failed: (e: unknown) => void,
) {
  const gen = useRef(0);
  const wasWaiting = useRef(false);
  const load = useCallback(
    (quiet = false) => {
      const g = gen.current;
      return getVehicle(id).then(
        (v) => {
          if (g !== gen.current) return;
          const left =
            wasWaiting.current && (v.status === 'IN_STOCK' || v.status === 'IN_SERVICE')
              ? v.status
              : null;
          wasWaiting.current = isWaiting(v);
          show(v, left, quiet);
        },
        (e: unknown) => {
          if (!quiet && g === gen.current) failed(e);
        },
      );
    },
    [id, show, failed],
  );
  const bump = useCallback(() => {
    gen.current++;
  }, []);
  useEffect(() => bump, [bump, id]);
  return { load, bump };
}

/** Polls every second for at most 30 s while `waiting`; `timedOut` then offers "Refresh". */
export function useReturnPoll(waiting: boolean, poll: () => Promise<unknown>) {
  const [timedOut, setTimedOut] = useState(false);
  useEffect(() => {
    if (!waiting) return;
    let n = 0;
    let pending = false;
    const timer = setInterval(() => {
      if (!pending) {
        pending = true;
        void poll().finally(() => {
          pending = false;
        });
      }
      if (++n === 30) {
        clearInterval(timer);
        setTimedOut(true);
      }
    }, 1000);
    return () => {
      clearInterval(timer);
      setTimedOut(false);
    };
  }, [waiting, poll]);
  return timedOut && waiting;
}

/** The return behind `returnId`, fetched once; `set` stores one the caller already has. */
export function useReturnData(
  returnId: string | null | undefined,
  canRead: boolean,
  onError: () => void,
) {
  const [ret, set] = useState<VehicleReturn | null>(null);
  useEffect(() => {
    if (!returnId || !canRead || ret?.id === returnId) return;
    let live = true;
    getReturn(returnId).then(
      (r) => live && set(r),
      () => live && onError(),
    );
    return () => {
      live = false;
    };
  }, [returnId, canRead, ret, onError]);
  return [ret, set] as const;
}
