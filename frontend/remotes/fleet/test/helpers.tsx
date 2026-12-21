// Shared test helpers. Contract every Fleet UI test relies on (implementation must match):
// - `src/App.tsx` default-exports `App`, relative routes (index list, `new`, `:id`), mounted under `/fleet/*`.
// - All data goes through `fetch('/api/fleet/...')`; `init.method` and a JSON string `init.body` are passed.
// - Fields are found by label: VIN, Make, Model, Year, List price, Mileage (form). "Mileage reading" lives in the
//   "Record mileage" dialog, opened by the button of that name (design D9).
// - A field error is an element referenced by the input's `aria-describedby`, input has `aria-invalid="true"`.
import { AuthProvider, type User } from '@erp/auth';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { expect, vi } from 'vitest';
import App from '../src/App';

export type Vehicle = {
  id: string;
  vin: string;
  make: string;
  model: string;
  year: number;
  listPrice: string;
  leaseListPrice?: string | null; // set on every LEASED vehicle
  mileageKm: number;
  status: 'IN_STOCK' | 'LEASED' | 'IN_SERVICE' | 'SOLD';
  version: number;
};

export const golf: Vehicle = {
  id: '11111111-1111-4111-8111-111111111111',
  vin: 'WVWZZZ1KZAW000001',
  make: 'Volkswagen',
  model: 'Golf',
  year: 2024,
  listPrice: '28990.00',
  mileageKm: 12500,
  status: 'IN_STOCK',
  version: 0,
};

export const passat: Vehicle = {
  ...golf,
  id: '22222222-2222-4222-8222-222222222222',
  vin: 'WVWZZZ3CZWE000002',
  model: 'Passat',
  listPrice: '35000.50',
  mileageKm: 800,
};

export const page = (items: Vehicle[], extra: { page?: number; total?: number } = {}) => ({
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

export const fleetManager: User = {
  username: 'fleet',
  name: 'Fleet Manager',
  roles: ['fleet-manager'],
};
export const sales: User = { username: 'sales', name: 'Sales Rep', roles: ['sales'] };
export const admin: User = { username: 'admin', name: 'Admin', roles: ['admin'] };

// `/api/me` is answered here (signed-out when `user` is null) and is not recorded in `calls`.
export function mockApi(
  handler: (call: Call) => Response | Promise<Response>,
  user: User | null = fleetManager,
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
          <Route path="/fleet/*" element={<App />} />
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

// Dialog helpers (design D1, D4, D6). Escape is the cancelable `cancel` event the browser fires; a backdrop click
// is a click whose target is the <dialog> element itself.
export const dialogEl = () => screen.getByRole('dialog') as HTMLDialogElement;
export const escape = (el: HTMLElement = dialogEl()) => {
  const e = new Event('cancel', { cancelable: true });
  fireEvent(el, e);
  return e;
};
export const backdrop = () => fireEvent.click(dialogEl());
export const inDialog = (el: HTMLElement) => dialogEl().contains(el);
// Text of the alert region(s) of the open dialog / of the page outside any dialog.
export const dialogAlert = () => dialogEl().querySelector('[role="alert"]')?.textContent ?? '';
export const pageAlertText = () =>
  screen
    .queryAllByRole('alert')
    .filter((a) => !a.closest('dialog'))
    .map((a) => a.textContent ?? '')
    .join('')
    .trim();
export const heading = () => screen.getByRole('heading', { level: 1 });
export const focusOnHeading = () => waitFor(() => expect(document.activeElement).toBe(heading()));

// Opens "Record mileage" and returns its field.
export async function openMileage() {
  fireEvent.click(await screen.findByRole('button', { name: 'Record mileage' }));
  await screen.findByRole('dialog', { name: 'Record mileage' });
  return screen.getByLabelText('Mileage reading') as HTMLInputElement;
}
export const save = () => fireEvent.click(within(dialogEl()).getByRole('button', { name: 'Save' }));

// Swap helpers (task 5.1, specs `fleet-ui` "Swap a vehicle from the detail"): the in-stock list endpoint is
// `GET /api/fleet/vehicles?status=IN_STOCK&minListPrice=&maxListPrice=&page=&size=100`. `stockPage` answers like the
// server: it keeps the vehicles inside the requested band (exact cents) and slices the requested page.
const cents = (v: string | null) => {
  if (v === null) return null;
  const [i = '0', f = ''] = v.split('.');
  return Number(i) * 100 + Number(f.padEnd(2, '0'));
};
export function stockPage(c: Call, items: Vehicle[]) {
  const min = cents(c.search.get('minListPrice'));
  const max = cents(c.search.get('maxListPrice'));
  const size = Number(c.search.get('size') ?? 20);
  const n = Number(c.search.get('page') ?? 0);
  const inBand = items.filter(
    (v) =>
      (min === null || cents(v.listPrice)! >= min) && (max === null || cents(v.listPrice)! <= max),
  );
  return json({
    items: inBand.slice(n * size, (n + 1) * size),
    page: n,
    size,
    total: inBand.length,
  });
}
// A vehicle of `listPrice` in stock, with an id and VIN derived from `n`.
export const stockCar = (n: number, listPrice: string): Vehicle => ({
  ...golf,
  id: `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`,
  vin: `WVWZZZ1JZXW${String(n).padStart(6, '0')}`,
  listPrice,
  mileageKm: 300,
});
