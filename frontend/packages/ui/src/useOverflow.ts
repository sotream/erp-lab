import { useEffect, useState, type RefObject } from 'react';

export function useOverflow(ref: RefObject<HTMLElement | null>): boolean {
  const [overflow, setOverflow] = useState(false);
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const check = () =>
      setOverflow(el.scrollWidth > el.clientWidth || el.scrollHeight > el.clientHeight);
    check();
    if (typeof ResizeObserver === 'undefined') return; // e.g. jsdom: measure once
    const ro = new ResizeObserver(check);
    ro.observe(el);
    return () => ro.disconnect();
  }, [ref]);
  return overflow;
}
