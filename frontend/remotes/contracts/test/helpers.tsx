// Shared test helpers. Contract every Contracts UI test relies on (implementation must match):
// - `src/App.tsx` default-exports `App` with relative routes (index list, `calculator`, `:id`), mounted under
//   `/contracts/*`.
// - All data goes through `fetch('/api/...')`; `init.method` and a JSON string `init.body` are passed.
// - A field error is an element referenced by the input's `aria-describedby`; the input has `aria-invalid="true"`.
// - 422 problem bodies list fields as `{errors: [{field, message}]}`.
// - Amounts are JSON strings and are shown as plain two-decimal text (a thousands separator is tolerated by the
//   tests that look at totals).
// - The cancel form lives in a dialog (design D1, D5, D6, D9): openers "Cancel draft" (draft) and "Cancel contract"
//   (signing, or signed and not started) on the page; the dialog has the same title as the opener at the time it
//   opened, an h2, textbox "Reason" and the buttons "Close", "Keep contract" and "Confirm", and its own `role="alert"`
//   paragraph for its errors (403, 409 that is still offered). Field errors (blank, 422) sit on "Reason".
// - Contract stubs are built from the shared quote fixture, never typed by hand.
import { AuthProvider, type User } from '@erp/auth';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { expect, vi } from 'vitest';
import quote from '../../../fixtures/quote-worked-example.json' with { type: 'json' };
import App from '../src/App';

export { quote };

export const customerName = 'Olena Koval';

export type Contract = ReturnType<typeof contractOf>;

function contractOf(over: Record<string, unknown> = {}) {
  return {
    id: '55555555-5555-4555-8555-555555555555',
    applicationId: '33333333-3333-4333-8333-333333333333',
    customerId: '11111111-1111-4111-8111-111111111111',
    customerName,
    vehicle: {
      id: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
      vin: 'WVWZZZ1KZAW000001',
      make: 'Volkswagen',
      model: 'Golf',
      listPrice: '24000.00',
    },
    termMonths: 48,
    downPayment: '4800.00',
    residualPercent: '30.00',
    residualValue: quote.residualValue,
    kmPerYear: 15000,
    annualRate: quote.annualRate,
    monthlyPayment: quote.monthlyPayment,
    totalPayments: quote.totalPayments,
    totalInterest: quote.totalInterest,
    startDate: '2027-01-01',
    status: 'DRAFT' as 'DRAFT' | 'CANCELLED',
    cancellation: null as null | { reason: string; cancelledBy: string; cancelledAt: string },
    createdBy: 'sales',
    version: 0,
    ...over,
  };
}

// Detail answer (with schedule).
export const draft = contractOf({ schedule: quote.schedule });
export const cancelled = {
  ...draft,
  status: 'CANCELLED' as const,
  version: 1,
  cancellation: {
    reason: 'Customer changed the car',
    cancelledBy: 'sales',
    cancelledAt: '2026-12-16T09:30:00Z',
  },
};

// List summaries (no schedule), newest first.
export const newer = contractOf({
  id: '66666666-6666-4666-8666-666666666666',
  customerName: 'Nordlicht Logistik GmbH',
  vehicle: { ...draft.vehicle, make: 'BMW', model: 'i4' },
  monthlyPayment: '512.40',
});
export const older = contractOf({ status: 'CANCELLED' });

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

export const sales: User = { username: 'sales', name: 'Sales Rep', roles: ['sales'] };
export const credit: User = {
  username: 'credit',
  name: 'Credit Officer',
  roles: ['credit-officer'],
};

// `/api/me` is answered here (signed-out when `user` is null) and is not recorded in `calls`.
export function mockApi(
  handler: (call: Call) => Response | Promise<Response>,
  user: User | null = sales,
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

export const where = () => document.querySelector('[data-testid="where"]')!.textContent;

// Async: waits until `/api/me` has been answered and AuthProvider has settled.
export async function renderApp(entry: string) {
  const result = render(
    <AuthProvider>
      <MemoryRouter initialEntries={[entry]}>
        <Routes>
          <Route path="/contracts/*" element={<App />} />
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

// Dialog helpers (design D1, D4, D6). Escape is the cancelable `cancel` event the browser fires. `queryByRole('alert')`
// also matches an empty region, so alerts are read through these helpers.
export const dialogEl = () => screen.getByRole('dialog') as HTMLDialogElement;
export const escape = (el: HTMLElement = dialogEl()) => {
  const e = new Event('cancel', { cancelable: true });
  fireEvent(el, e);
  return e;
};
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
export const reasonField = () =>
  screen.getByRole('textbox', { name: 'Reason' }) as HTMLInputElement;
export const type = (value: string) => fireEvent.change(reasonField(), { target: { value } });
// Enter in a field: the key events, then what a browser does by default (implicit submission of a one-line input
// in a form) unless the page prevented it.
export function enter(el: HTMLElement) {
  const proceed = fireEvent.keyDown(el, { key: 'Enter', code: 'Enter' });
  fireEvent.keyPress(el, { key: 'Enter', code: 'Enter', charCode: 13 });
  const form = el.closest('form');
  if (proceed && form && el.localName === 'input') form.requestSubmit();
  fireEvent.keyUp(el, { key: 'Enter', code: 'Enter' });
}

// Synchronous: the opener must already be on the page (never inside a dialog). Works under fake timers.
export function openDialog(name: string) {
  fireEvent.click(screen.getByRole('button', { name }));
  return screen.getByRole('dialog', { name }) as HTMLDialogElement;
}
export async function open(name: string) {
  await screen.findByRole('button', { name });
  return openDialog(name);
}
