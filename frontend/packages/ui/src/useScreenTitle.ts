import { useCallback, useEffect, useRef } from 'react';
import { useLocation } from 'react-router';

// Module-level on purpose: @erp/ui is a Module Federation singleton, so every hook instance shares this (design D4).
let last: { key: string; pathname: string } | null = null;
let pending = false;
let lastTitleEl: HTMLElement | null = null;
// The element that had focus when the navigation began (a nav link): the screen heading may replace it.
let trigger: Element | null = null;

function applyPending(el: HTMLElement | null) {
  if (!pending || !el || el === document.activeElement) return;
  const active = document.activeElement;
  if (!active || active === document.body || active === lastTitleEl || active === trigger) {
    el.focus();
    lastTitleEl = el;
    trigger = null; // no stale DOM reference; lastTitleEl covers the shell-to-remote handoff
  }
}

export function useScreenTitle(title: string) {
  const { key, pathname } = useLocation();
  const el = useRef<HTMLElement | null>(null);

  const titleRef = useCallback((node: HTMLElement | null) => {
    el.current = node;
    if (!node) return;
    node.tabIndex = -1;
    applyPending(node);
  }, []);

  useEffect(() => {
    document.title = `${title} · erp-lab`;
  }, [title]);

  useEffect(() => {
    if (last?.key !== key) {
      pending = last !== null && last.pathname !== pathname;
      trigger = pending ? document.activeElement : null;
      last = { key, pathname };
    }
    applyPending(el.current);
  }, [key, pathname]);

  const focusTitle = useCallback(() => {
    el.current?.focus();
  }, []);

  return { titleRef, focusTitle };
}
