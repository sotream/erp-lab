// "Icons on primary actions" (Customers): each action carries an svg and keeps its text name.
import { fireEvent, screen, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  credit,
  fullApp,
  json,
  mockApi,
  olena,
  page,
  problem,
  renderApp,
  type Call,
} from './helpers';

const hasSvg = (el: HTMLElement) => el.querySelector('svg') !== null;

test('Customers actions: Register customer shows an icon', async () => {
  mockApi(() => json(page([olena])));
  await renderApp('/customers');
  expect(hasSvg(await screen.findByRole('link', { name: 'Register customer' }))).toBe(true);
});

test('Customers actions: the search field shows a search icon, its name is Search customers', async () => {
  mockApi(() => json(page([olena])));
  await renderApp('/customers');
  const input = await screen.findByRole('searchbox', { name: 'Search customers' });
  const wrapper = input.parentElement!;
  expect(wrapper.querySelector('svg')).not.toBeNull();
  expect(screen.getAllByRole('searchbox')).toHaveLength(1);
});

test('Customers actions: New application shows an icon', async () => {
  mockApi((c: Call) => (c.path === `/api/customers/${olena.id}` ? json(olena) : json(page([]))));
  await renderApp(`/customers/${olena.id}`);
  expect(hasSvg(await screen.findByRole('link', { name: 'New application' }))).toBe(true);
});

test('Customers actions: Back to customers shows an icon', async () => {
  mockApi(() => problem(404));
  await renderApp('/customers/99999999-9999-4999-8999-999999999999');
  expect(hasSvg(await screen.findByRole('link', { name: 'Back to customers' }))).toBe(true);
});

test('Customers actions: Back to applications shows an icon', async () => {
  mockApi(() => problem(404));
  await renderApp('/customers/applications/99999999-9999-4999-8999-999999999999');
  expect(hasSvg(await screen.findByRole('link', { name: 'Back to applications' }))).toBe(true);
});

test('Decision buttons: Decide shows check, Approve shows check and Reject shows x', async () => {
  mockApi((c: Call) => {
    if (c.path === `/api/applications/${fullApp.id}`) return json(fullApp);
    if (c.path === `/api/customers/${olena.id}`) return json(olena);
    return problem(404);
  }, credit);
  await renderApp(`/customers/applications/${fullApp.id}`);
  const decide = await screen.findByRole('button', { name: 'Decide' });
  expect(hasSvg(decide)).toBe(true);
  fireEvent.click(decide);
  const dialog = screen.getByRole('dialog', { name: 'Decide application' });
  const approve = within(dialog).getByRole('button', { name: 'Approve' });
  const reject = within(dialog).getByRole('button', { name: 'Reject' });
  expect(hasSvg(approve)).toBe(true);
  expect(hasSvg(reject)).toBe(true);
  // `check` on Decide and Approve, a different glyph (`x`) on Reject.
  const glyph = (el: HTMLElement) => el.querySelector('svg')!.innerHTML;
  expect(glyph(approve)).toBe(glyph(decide));
  expect(glyph(reject)).not.toBe(glyph(approve));
});
