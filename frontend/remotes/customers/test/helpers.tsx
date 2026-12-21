// Shared test helpers. Contract every Customers UI test relies on (implementation must match):
// - `src/App.tsx` default-exports `App` with relative routes (index list, `new`, `:id`), mounted under `/customers/*`.
// - All data goes through `fetch('/api/...')`; `init.method` and a JSON string `init.body` are passed.
// - A field error is an element referenced by the input's `aria-describedby`; the input has `aria-invalid="true"`.
// - 422 problem bodies list fields as `{errors: [{field, message}]}` (same shape as Fleet).
import { AuthProvider, type User } from '@erp/auth';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { expect, vi } from 'vitest';
import App from '../src/App';

export type Customer = {
  id: string;
  kind: 'PERSON' | 'COMPANY';
  firstName?: string;
  lastName?: string;
  dateOfBirth?: string;
  companyName?: string;
  registrationNumber?: string;
  email: string;
  registeredAt: string;
  version: number;
};

export const olena: Customer = {
  id: '11111111-1111-4111-8111-111111111111',
  kind: 'PERSON',
  firstName: 'Olena',
  lastName: 'Koval',
  dateOfBirth: '1990-04-12',
  email: 'olena@example.com',
  registeredAt: '2026-01-10T09:00:00Z',
  version: 0,
};

export const nordlicht: Customer = {
  id: '22222222-2222-4222-8222-222222222222',
  kind: 'COMPANY',
  companyName: 'Nordlicht Logistik GmbH',
  registrationNumber: 'HRB 123456',
  email: 'fleet@nordlicht.example',
  registeredAt: '2026-01-11T09:00:00Z',
  version: 0,
};

export type Application = {
  id: string;
  customerId: string;
  vehicle: { id: string; vin: string; make: string; model: string; listPrice: string };
  status: 'APPROVED' | 'IN_REVIEW' | 'REJECTED';
  score: number;
  submittedAt: string;
  version: number;
};

const vehicle = {
  id: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
  vin: 'WVWZZZ1KZAW000001',
  make: 'Volkswagen',
  model: 'Golf',
  listPrice: '24000.00',
};

export const newer: Application = {
  id: '33333333-3333-4333-8333-333333333333',
  customerId: olena.id,
  vehicle,
  status: 'IN_REVIEW',
  score: 55,
  submittedAt: '2026-03-02T10:00:00Z',
  version: 0,
};

export const older: Application = {
  ...newer,
  id: '44444444-4444-4444-8444-444444444444',
  vehicle: { ...vehicle, vin: 'WBA00000000000002', make: 'BMW', model: 'i4' },
  status: 'APPROVED',
  score: 94,
  submittedAt: '2026-02-01T10:00:00Z',
};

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
export const accountant: User = {
  username: 'accountant',
  name: 'Accountant',
  roles: ['accountant'],
};
export const admin: User = { username: 'admin', name: 'Admin', roles: ['admin'] };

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
  return <output data-testid="where">{l.pathname + l.search}</output>;
}

export const where = () => document.querySelector('[data-testid="where"]')!.textContent;

// Async: waits until `/api/me` has been answered and AuthProvider has settled.
export async function renderApp(entry: string) {
  const result = render(
    <AuthProvider>
      <MemoryRouter initialEntries={[entry]}>
        <Routes>
          <Route path="/customers/*" element={<App />} />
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

// Full application as returned by GET /api/applications/<id> (amounts are JSON strings).
export const inStockCar = {
  id: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
  vin: 'WVWZZZ1KZAW000001',
  make: 'Volkswagen',
  model: 'Golf',
  listPrice: '24000.00',
  status: 'IN_STOCK',
};

export const fullApp = {
  ...newer,
  termMonths: 48,
  downPayment: '4800.00',
  monthlyIncome: '5200.00',
  monthlyObligations: '310.00',
  paymentEstimate: '400.00',
  reasons: [
    'Monthly burden 13.65% is within the 35% limit',
    'Down payment is below 10% of the list price',
  ],
  decision: null as null | { reason: string; decidedBy: string; decidedAt: string },
};

export const decidedApp = {
  ...fullApp,
  status: 'APPROVED' as const,
  version: 1,
  decision: { reason: 'Stable employment', decidedBy: 'credit', decidedAt: '2026-03-03T11:30:00Z' },
};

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
export const messages = () =>
  screen.queryAllByRole('alert').filter((a) => (a.textContent ?? '').trim() !== '');
export const heading = () => screen.getByRole('heading', { level: 1 });
export const focusOnHeading = () => waitFor(() => expect(document.activeElement).toBe(heading()));
export const button = (name: string) => within(dialogEl()).getByRole('button', { name });
export const press = (name: string) => fireEvent.click(button(name));
export const reasonField = () =>
  screen.getByRole('textbox', { name: 'Reason' }) as HTMLTextAreaElement | HTMLInputElement;
export const type = (value: string) => fireEvent.change(reasonField(), { target: { value } });
export async function open(name: string) {
  fireEvent.click(await screen.findByRole('button', { name }));
  return screen.getByRole('dialog', { name: 'Decide application' }) as HTMLDialogElement;
}
