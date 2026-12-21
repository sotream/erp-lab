import { render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { Dashboard } from '../src/Dashboard';
import type { RemoteEntry } from '../src/manifest';

const entry = (name: string, label: string): RemoteEntry => ({
  name,
  url: 'http://x',
  route: `/${name}`,
  label,
  icon: 'car',
});
const user = { username: 'a', name: 'Ada Lovelace', roles: ['accountant'] };
const now = new Date('2031-01-12T09:00:00');

const invoice = (o: Record<string, unknown>) => ({
  id: String(Math.random()),
  customerName: 'Nordlicht Logistik GmbH',
  installment: 1,
  installments: 48,
  dueDate: '2031-01-01',
  amount: '300.00',
  lateFees: '0.00',
  paid: '0.00',
  outstanding: '300.00',
  status: 'ISSUED',
  ...o,
});

function stub(routes: Record<string, unknown>) {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: unknown) => {
      const hit = Object.entries(routes).find(([k]) => String(url).includes(k));
      return hit ? Response.json(hit[1]) : new Response('no', { status: 404 });
    }),
  );
}
const show = (entries: RemoteEntry[]) =>
  render(
    <MemoryRouter>
      <Dashboard user={user} entries={entries} counts={{ billing: 2 }} now={now} />
    </MemoryRouter>,
  );

afterEach(() => vi.unstubAllGlobals());

it('Greets by first name and shows receivables, overdue and the attention list from real data', async () => {
  stub({
    '/api/billing/invoices': {
      items: [
        invoice({ id: 'o', status: 'OVERDUE', outstanding: '126.99', lateFees: '10.00' }),
        invoice({ id: 'i', customerName: 'Olena Koval', dueDate: '2031-02-10' }),
      ],
    },
  });
  show([entry('billing', 'Billing')]);
  expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('Good morning, Ada');
  expect(await screen.findByLabelText('Outstanding receivables')).toBeTruthy();
  const overdue = await screen.findByLabelText('Overdue');
  expect(within(overdue).getByText(/1 invoice, incl\. €10\.00 late fees/)).toBeTruthy();
  const attention = screen.getByRole('region', { name: 'Needs attention' });
  expect(within(attention).getByText('Nordlicht Logistik GmbH')).toBeTruthy();
  expect(within(attention).getByText(/11 days overdue/)).toBeTruthy();
  const upcoming = screen.getByRole('region', { name: 'Upcoming installments' });
  expect(within(upcoming).getByText('Olena Koval')).toBeTruthy();
  expect(within(upcoming).getByText('Issued')).toBeTruthy();
});

it('Leaves out widgets whose module the user cannot open or whose request fails', async () => {
  stub({});
  show([entry('fleet', 'Fleet')]);
  expect(screen.queryByLabelText('Outstanding receivables')).toBeNull();
  expect(screen.queryByLabelText('Overdue')).toBeNull();
  expect(screen.queryByRole('region', { name: 'Upcoming installments' })).toBeNull();
  expect(screen.getByRole('link', { name: /Fleet/ }).getAttribute('href')).toBe('/fleet');
});

it('Shows fleet utilisation from vehicle statuses', async () => {
  stub({
    '/api/fleet/vehicles': {
      items: [
        { id: '1', make: 'VW', model: 'Golf', status: 'LEASED' },
        { id: '2', make: 'Fiat', model: '500', status: 'IN_SERVICE' },
        { id: '3', make: 'BMW', model: '320d', status: 'IN_STOCK' },
        { id: '4', make: 'Audi', model: 'A3', status: 'SOLD' },
      ],
    },
  });
  show([entry('fleet', 'Fleet')]);
  const card = await screen.findByLabelText('Fleet utilisation');
  expect(within(card).getByRole('img').getAttribute('aria-label')).toBe(
    '1 leased, 1 in service, 1 in stock',
  );
  expect(within(card).getByText('33%')).toBeTruthy();
  const attention = screen.getByRole('region', { name: 'Needs attention' });
  expect(within(attention).getByText('Fiat 500')).toBeTruthy();
});
