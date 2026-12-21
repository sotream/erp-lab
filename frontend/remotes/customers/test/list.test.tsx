// Contract, list at `/customers` (GET /api/customers?q=<text>&page=<n>&size=20; q omitted when empty):
// - A `table` with a row per customer; each row has a link named by the display name (person "First Last",
//   company name) to `/customers/<id>`, plus the kind, email and registration number as text.
// - Search: `searchbox` named "Search customers"; typing applies the filter without a submit button (debounce under 1 s).
// - "Register customer": link to /customers/new, only for sales and admin.
// - Loading: the `table` carries aria-busy="true". Empty: "No customers yet". Error: role `alert` + button "Retry".
import { fireEvent, screen, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  accountant,
  admin,
  credit,
  deferred,
  json,
  mockApi,
  nordlicht,
  olena,
  page,
  problem,
  renderApp,
  sales,
} from './helpers';

test('Search', async () => {
  const calls = mockApi((c) =>
    json(page(c.search.get('q') === 'kov' ? [olena] : [olena, nordlicht])),
  );
  await renderApp('/customers');
  expect(await screen.findByRole('link', { name: 'Nordlicht Logistik GmbH' })).toBeTruthy();
  fireEvent.change(screen.getByRole('searchbox', { name: 'Search customers' }), {
    target: { value: 'kov' },
  });
  await screen.findByRole('link', { name: 'Olena Koval' });
  await new Promise((r) => setTimeout(r, 0));
  expect(await screen.findAllByRole('row')).toHaveLength(2);
  expect(screen.queryByRole('link', { name: 'Nordlicht Logistik GmbH' })).toBeNull();
  expect(calls.at(-1)!.search.get('q')).toBe('kov');
});

test('List with data', async () => {
  mockApi(() => json(page([olena, nordlicht])));
  await renderApp('/customers');
  const link = await screen.findByRole('link', { name: 'Olena Koval' });
  expect(link.getAttribute('href')).toBe(`/customers/${olena.id}`);
  const rows = screen.getAllByRole('row').slice(1);
  expect(rows).toHaveLength(2);
  expect(within(rows[0]!).getByText('olena@example.com')).toBeTruthy();
  expect(within(rows[1]!).getByText('HRB 123456')).toBeTruthy();
});

test.each([
  ['sales', sales, true],
  ['admin', admin, true],
  ['credit', credit, false],
  ['accountant', accountant, false],
])('Read-only users: %s', async (_n, user, canRegister) => {
  mockApi(() => json(page([olena])), user);
  await renderApp('/customers');
  await screen.findByRole('link', { name: 'Olena Koval' });
  const links = screen.queryAllByRole('link', { name: 'Register customer' });
  expect(links).toHaveLength(canRegister ? 1 : 0);
  if (canRegister) expect(links[0]!.getAttribute('href')).toBe('/customers/new');
});

test('Empty for a writer', async () => {
  mockApi(() => json(page([])));
  await renderApp('/customers');
  expect(await screen.findByText('No customers yet')).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Register customer' }).getAttribute('href')).toBe(
    '/customers/new',
  );
});

test('Empty for a read-only user', async () => {
  mockApi(() => json(page([])), credit);
  await renderApp('/customers');
  expect(await screen.findByText('No customers yet')).toBeTruthy();
  expect(screen.queryByRole('link', { name: 'Register customer' })).toBeNull();
});

test('Loading and error', async () => {
  const slow = deferred<Response>();
  let n = 0;
  mockApi(() => (n++ === 0 ? slow.promise : json(page([olena]))));
  await renderApp('/customers');
  const table = await screen.findByRole('table');
  expect(table.getAttribute('aria-busy')).toBe('true');
  slow.resolve(problem(500));
  expect(await screen.findByRole('alert')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
  expect(await screen.findByRole('link', { name: 'Olena Koval' })).toBeTruthy();
});
