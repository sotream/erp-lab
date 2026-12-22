import {
  useEffect,
  useId,
  useLayoutEffect,
  useRef,
  useState,
  type ReactNode,
  type RefObject,
} from 'react';
import { Icon } from '@erp/icons';

// Modal form dialog (design D1, D2, D4): mounted means open; the screen unmounts it to close.
export function Dialog({
  title,
  onClose,
  returnFocusTo,
  focusFallback,
  busy,
  dirty,
  onBack,
  alert,
  actions,
  children,
}: {
  title: string;
  onClose: () => void;
  returnFocusTo: RefObject<HTMLElement | null>;
  focusFallback: () => void;
  busy?: boolean;
  dirty?: boolean;
  onBack?: () => void;
  alert?: string;
  actions: ReactNode;
  children: ReactNode;
}) {
  const [frozenTitle] = useState(title);
  const id = useId();
  const dialog = useRef<HTMLDialogElement>(null);
  const body = useRef<HTMLDivElement>(null);
  const row = useRef<HTMLDivElement>(null);
  // the unmount cleanup must see the latest props, not the first render's
  const latest = useRef({ returnFocusTo, focusFallback });
  useLayoutEffect(() => {
    latest.current = { returnFocusTo, focusFallback };
  });
  const downOn = useRef<EventTarget | null>(null);

  useLayoutEffect(() => {
    const el = dialog.current;
    if (!el) return;
    if (!el.open) el.showModal();
    const first =
      body.current?.querySelector<HTMLElement>(
        'input:not([type=hidden]):not(:disabled), [role=combobox]:not(:disabled), textarea:not(:disabled)',
      ) ??
      body.current?.querySelector<HTMLElement>('button:not(:disabled)') ??
      row.current?.querySelector<HTMLElement>('button:not(:disabled)');
    first?.focus();
  }, []);

  useEffect(() => {
    const el = dialog.current;
    return () => {
      // StrictMode's simulated unmount leaves the dialog connected: not a real close
      if (el?.isConnected) return;
      const opener = latest.current.returnFocusTo.current;
      if (opener?.isConnected && !(opener as HTMLButtonElement).disabled) opener.focus();
      else latest.current.focusFallback();
    };
  }, []);

  return (
    <dialog
      ref={dialog}
      className="ui-dialog"
      aria-labelledby={id}
      onCancel={(e) => {
        e.preventDefault();
        if (busy) return;
        if (onBack) onBack();
        else onClose();
      }}
      onClose={onClose}
      onPointerDown={(e) => {
        downOn.current = e.target;
      }}
      onClick={(e) => {
        // a drag that started inside the frame and ended on the backdrop must not close
        const down = downOn.current;
        downOn.current = null;
        if (e.target === e.currentTarget && (!down || down === e.currentTarget) && !busy && !dirty)
          onClose();
      }}
    >
      <div className="ui-dialog-frame">
        <header className="ui-dialog-head">
          <h2 id={id}>{frozenTitle}</h2>
          <button type="button" className="ui-dialog-close" disabled={busy} onClick={onClose}>
            <Icon name="x" />
            <span className="visually-hidden">Close</span>
          </button>
        </header>
        <div className="ui-dialog-body" ref={body}>
          {children}
        </div>
        <div className="ui-dialog-actions" ref={row}>
          <p role="alert" className="ui-dialog-alert">
            {alert}
          </p>
          {actions}
        </div>
      </div>
    </dialog>
  );
}
