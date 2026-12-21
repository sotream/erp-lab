import { useSyncExternalStore } from 'react';

const QUERY = '(prefers-reduced-motion: reduce)';

function subscribe(cb: () => void) {
  if (typeof window.matchMedia !== 'function') return () => {};
  const mq = window.matchMedia(QUERY);
  mq.addEventListener('change', cb);
  return () => mq.removeEventListener('change', cb);
}

const get = () => typeof window.matchMedia === 'function' && window.matchMedia(QUERY).matches;

/** False where matchMedia is missing (jsdom), so motion stays on there. */
export function useReducedMotion() {
  return useSyncExternalStore(subscribe, get, () => false);
}
