// Shared test helpers for the Billing UI tests. Contract the implementation must match (design D11, specs
// `billing-ui`, `accessibility`):
// - `src/App.tsx` default-exports `App` with relative routes (index list, `invoices/:id`), mounted under `/billing/*`.
// - Data goes through `fetch('/api/billing/...')` (`apiFetch`): GET /invoices?status=<SCHEDULED|ISSUED|OVERDUE|PAID|VOID>
//   &page=<n>&size=20 (status omitted for "All"), GET /invoices/<id>, POST /invoices/<id>/payments
//   `{amount, paidOn, version}` (amount as the typed string, paidOn as yyyy-MM-dd) answered 201 with the invoice.
// - Amounts are JSON strings shown as plain two-decimal text.
// - A field error is an element referenced by the input's `aria-describedby`; the input has `aria-invalid="true"`.
//   422 problem bodies list fields as `{errors: [{field, message}]}`.
// - Forms live in dialogs (design D1, D5, D9): openers "Record payment", "Waive late fees", "Issue credit note" on the
//   page; inside, "Save" (payment) or "Continue" (waiver, credit note), "Cancel", "Close", and on the confirmation
//   step "Back" plus "Waive fees" / "Issue". Each dialog is named by its h2 and has its own `role="alert"` paragraph.
// - Invoice stubs are built from the shared fixture `frontend/fixtures/invoice-overdue.json`, never typed by hand.
import { AuthProvider, type User } from '@erp/auth';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { expect, vi } from 'vitest';
import fixture from '../../../fixtures/invoice-overdue.json' with { type: 'json' };
import App from '../src/App';

export const customerName = fixture.customerName;

// Detail answers.
export const overdue = fixture;
export const issued = {
  ...fixture,
  status: 'ISSUED',
  lateFees: '0.00',
  paid: '0.00',
  outstanding: fixture.amount,
  version: 1,
  payments: [] as typeof fixture.payments,
  fees: [] as typeof fixture.fees,
};
// The same invoice after a payment of 100.00.
export const issuedAfterPayment = {
  ...issued,
  paid: '100.00',
  outstanding: '216.67',
  version: 2,
  payments: [
    {
      amount: '100.00',
      paidOn: '2027-01-20',
      recordedBy: 'accountant',
      recordedAt: '2027-01-20T09:00:00Z',
    },
  ],
};
export const paid = {
  ...issued,
  status: 'PAID',
  paid: fixture.amount,
  outstanding: '0.00',
  version: 4,
};
export const scheduled = { ...issued, status: 'SCHEDULED', issuedOn: null, version: 0 };
export const voided = { ...issued, status: 'VOID', version: 2 };
// Amount paid, only the late fees of 10.32 are open.
export const onlyFees = {
  ...fixture,
  paid: fixture.amount,
  outstanding: fixture.lateFees,
  payments: [{ ...fixture.payments[0]!, amount: fixture.amount }],
};

// List summaries (no lines).
type Summary = Omit<typeof fixture, 'payments' | 'fees'> & Record<string, unknown>;
const summary = (over: Record<string, unknown>) =>
  ({
    ...Object.fromEntries(
      Object.entries(fixture).filter(([k]) => k !== 'payments' && k !== 'fees'),
    ),
    ...over,
  }) as Summary;
export const first = summary({});
export const second = summary({
  id: '6c2d9a10-77aa-4b0e-8f31-5e4d3c2b1a09',
  customerName: 'Olena Koval',
  installment: 3,
  status: 'ISSUED',
  lateFees: '0.00',
  paid: '0.00',
  outstanding: '316.67',
});

export const page = <T,>(items: T[], extra: { page?: number; total?: number } = {}) => ({
  items,
  page: extra.page ?? 0,
  size: 20,
  total: extra.total ?? items.length,
});

export function json(body: unknown, status = 200, type = 'application/json') {
  return new Response(JSON.stringify(body), { status, headers: { 'content-type': type } });
}

export const problem = (status: number, extra: Record<string, unknown> = {}) =>
  json({ title: 'Problem', status, ...extra }, status, 'application/problem+json');

export function deferred<T>() {
  let resolve!: (v: T) => void;
  const promise = new Promise<T>((r) => {
    resolve = r;
  });
  return { promise, resolve };
}

export type Call = {
  method: string;
  path: string;
  search: URLSearchParams;
  body: Record<string, unknown> | undefined;
};

export const accountant: User = {
  username: 'accountant',
  name: 'Accountant',
  roles: ['accountant'],
};
export const admin: User = { username: 'admin', name: 'Admin', roles: ['admin'] };
export const sales: User = { username: 'sales', name: 'Sales Rep', roles: ['sales'] };
export const credit: User = {
  username: 'credit',
  name: 'Credit Officer',
  roles: ['credit-officer'],
};

// `/api/me` is answered here (signed-out when `user` is null) and is not recorded in `calls`.
export function mockApi(
  handler: (call: Call) => Response | Promise<Response>,
  user: User | null = accountant,
) {
  const calls: Call[] = [];
  globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const raw = input instanceof Request ? input.url : String(input);
    const url = new URL(raw, 'http://localhost');
    const call: Call = {
      method: (init?.method ?? (input instanceof Request ? input.method : 'GET')).toUpperCase(),
      path: url.pathname,
      search: url.searchParams,
      body: typeof init?.body === 'string' ? JSON.parse(init.body) : undefined,
    };
    if (call.path === '/api/me') return user ? json(user) : problem(401);
    calls.push(call);
    return handler(call);
  }) as typeof fetch;
  return calls;
}

function Where() {
  const l = useLocation();
  return <span data-testid="where">{l.pathname + l.search}</span>;
}

// Async: waits until `/api/me` has been answered and AuthProvider has settled.
export async function renderApp(entry: string) {
  const result = render(
    <AuthProvider>
      <MemoryRouter initialEntries={[entry]}>
        <Routes>
          <Route path="/billing/*" element={<App />} />
        </Routes>
        <Where />
      </MemoryRouter>
    </AuthProvider>,
  );
  await act(async () => {
    await new Promise((r) => setTimeout(r, 0));
  });
  return result;
}

export function errorOf(el: HTMLElement) {
  return (el.getAttribute('aria-describedby') ?? '')
    .split(' ')
    .map((id) => document.getElementById(id)?.textContent ?? '')
    .join(' ')
    .trim();
}

// Dialog helpers (design D1, D4, D6). Escape is the cancelable `cancel` event the browser fires; a backdrop click is a
// click whose target is the <dialog> element itself. `queryByRole('alert')` also matches an empty region, so alerts
// are read through these two helpers.
export const dialogEl = () => screen.getByRole('dialog') as HTMLDialogElement;
export const escape = (el: HTMLElement = dialogEl()) => {
  const e = new Event('cancel', { cancelable: true });
  fireEvent(el, e);
  return e;
};
export const backdrop = () => fireEvent.click(dialogEl());
export const dialogAlert = () => dialogEl().querySelector('[role="alert"]')?.textContent ?? '';
export const pageAlertText = () =>
  screen
    .queryAllByRole('alert')
    .filter((a) => !a.closest('dialog'))
    .map((a) => a.textContent ?? '')
    .join('')
    .trim();
// Every alert region that holds a message, inside a dialog or not.
export const messages = () =>
  screen.queryAllByRole('alert').filter((a) => (a.textContent ?? '').trim() !== '');
export const heading = () => screen.getByRole('heading', { level: 1 });
export const focusOnHeading = () => waitFor(() => expect(document.activeElement).toBe(heading()));
export const button = (name: string) => within(dialogEl()).getByRole('button', { name });
export const press = (name: string) => fireEvent.click(button(name));

// Openers on the page (never inside a dialog) and the dialog they open.
export const opener = (name: string) => screen.findByRole('button', { name });
export async function open(name: string) {
  fireEvent.click(await opener(name));
  return screen.findByRole('dialog', { name }) as Promise<HTMLDialogElement>;
}
