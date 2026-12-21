import type { RefObject } from 'react';
import type { Invoice } from './api';

/** What the invoice screen gives every action form: its answers and the dialog wiring (design D4, D6). */
export type FormProps = {
  i: Invoice;
  alert?: string;
  onDone: (i: Invoice) => void;
  onStale: () => void;
  onMissing: () => void;
  begin: () => () => boolean;
  onAlert: (message: string) => void;
  onClose: () => void;
  returnFocusTo: RefObject<HTMLElement | null>;
  focusFallback: () => void;
};
