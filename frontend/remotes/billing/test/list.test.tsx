// Contract, list at `/billing` (specs `billing-ui`: "Invoice list"). Assumed beyond the specs:
// - a `table` captioned "Invoices"; one row per invoice in the order given; the customer name is a link to
//   `/billing/invoices/<id>`; the row shows the installment as "3 of 48", the due date, amount, outstanding and the
//   status label (Scheduled, Issued, Overdue, Paid, Void).
// - a `combobox` named "Status" with options All, Scheduled, Issued, Overdue, Paid, Void.
// - pager: `navigation` "Pages" with buttons "Previous" / "Next" and the text "Page n of m", only when there is more
//   than one page.
// - loading: the table carries aria-busy="true"; empty: "No invoices yet"; empty with a filter: "No invoices match.";
//   failure: role `alert` and a button "Retry".
// - titles `Invoices · Billing · erp-lab` with `Loading: ` / `Error: ` prefixes.
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import { deferred, first, json, mockApi, page, problem, renderApp, second } from './helpers';

test('Full list', async () => {
  mockApi(() => json(page([first, second])));
  await renderApp('/billing');
  const link = await screen.findByRole('link', { name: first.customerName });
  expect(link.getAttribute('href')).toBe(`/billing/invoices/${first.id}`);
  expect(screen.getByRole('heading', { level: 1, name: 'Invoices' })).toBeTruthy();
  const rows = within(screen.getByRole('table', { name: 'Invoices' }))
    .getAllByRole('row')
    .slice(1);
  expect(rows).toHaveLength(2);
  expect(within(rows[0]!).getByText('1 of 48')).toBeTruthy();
  expect(within(rows[0]!).getByText('2027-02-01')).toBeTruthy();
  expect(within(rows[0]!).getByText('316.67')).toBeTruthy();
  expect(within(rows[0]!).getByText('126.99')).toBeTruthy();
  expect(within(rows[0]!).getByText('Overdue')).toBeTruthy();
  expect(within(rows[1]!).getByRole('link', { name: 'Olena Koval' })).toBeTruthy();
  expect(within(rows[1]!).getByText('3 of 48')).toBeTruthy();
  expect(within(rows[1]!).getByText('Issued')).toBeTruthy();
  await waitFor(() => expect(document.title).toBe('Invoices · Billing · erp-lab'));
});

test('Filter by status', async () => {
  const calls = mockApi((c) =>
    json(
      c.search.get('status') === 'OVERDUE'
        ? page([first])
        : page([first, second], { page: Number(c.search.get('page') ?? 0), total: 45 }),
    ),
  );
  await renderApp('/billing');
  await screen.findByRole('link', { name: 'Olena Koval' });
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  await waitFor(() => expect(calls.at(-1)!.search.get('page')).toBe('1'));
  await screen.findByText('Page 2 of 3');
  fireEvent.change(screen.getByRole('combobox', { name: 'Status' }), {
    target: { value: 'OVERDUE' },
  });
  await waitFor(() => expect(screen.queryByRole('link', { name: 'Olena Koval' })).toBeNull());
  expect(calls.at(-1)!.search.get('status')).toBe('OVERDUE');
  expect(calls.at(-1)!.search.get('page')).toBe('0');
  expect(calls.at(-1)!.path).toBe('/api/billing/invoices');
});

test('Status filter options', async () => {
  mockApi(() => json(page([first])));
  await renderApp('/billing');
  await screen.findByRole('link', { name: first.customerName });
  const names = within(screen.getByRole('combobox', { name: 'Status' }))
    .getAllByRole('option')
    .map((o) => o.textContent);
  expect(names).toEqual(['All', 'Scheduled', 'Issued', 'Overdue', 'Paid', 'Void']);
});

test('Pager', async () => {
  const calls = mockApi((c) =>
    json(page([first], { page: Number(c.search.get('page') ?? 0), total: 45 })),
  );
  await renderApp('/billing');
  const nav = await screen.findByRole('navigation', { name: 'Pages' });
  expect(within(nav).getByText('Page 1 of 3')).toBeTruthy();
  expect(within(nav).getByRole('button', { name: 'Previous' }).hasAttribute('disabled')).toBe(true);
  fireEvent.click(within(nav).getByRole('button', { name: 'Next' }));
  await screen.findByText('Page 2 of 3');
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  await screen.findByText('Page 3 of 3');
  expect(screen.getByRole('button', { name: 'Next' }).hasAttribute('disabled')).toBe(true);
  expect(calls.at(-1)!.search.get('page')).toBe('2');
  expect(calls.at(-1)!.search.get('size')).toBe('20');
});

test('No pager for one page', async () => {
  mockApi(() => json(page([first, second])));
  await renderApp('/billing');
  await screen.findByRole('link', { name: first.customerName });
  expect(screen.queryByRole('navigation', { name: 'Pages' })).toBeNull();
});

test('Empty', async () => {
  mockApi(() => json(page([])));
  await renderApp('/billing');
  expect(await screen.findByText('No invoices yet')).toBeTruthy();
});

test('Empty with a filter', async () => {
  mockApi((c) => json(c.search.get('status') ? page([]) : page([first])));
  await renderApp('/billing');
  await screen.findByRole('link', { name: first.customerName });
  fireEvent.change(screen.getByRole('combobox', { name: 'Status' }), { target: { value: 'VOID' } });
  expect(await screen.findByText('No invoices match.')).toBeTruthy();
});

test('Loading and error', async () => {
  const slow = deferred<Response>();
  let n = 0;
  mockApi(() => (n++ === 0 ? slow.promise : json(page([second]))));
  await renderApp('/billing');
  const table = await screen.findByRole('table');
  expect(table.getAttribute('aria-busy')).toBe('true');
  expect(document.title).toBe('Loading: Invoices · Billing · erp-lab');
  slow.resolve(problem(500));
  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(document.title).toBe('Error: Invoices · Billing · erp-lab');
  fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
  expect(await screen.findByRole('link', { name: 'Olena Koval' })).toBeTruthy();
});
