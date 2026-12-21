// Spec fleet-ui, requirement "A status change is visible". Design D3: after a successful move to a different
// status the status element (found by its text) carries `data-changed`; nothing else sets it.
// The CSS animation itself and reduced motion are checked in e2e/status-cue.spec.ts.
import { fireEvent, screen } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  golf,
  json,
  mockApi,
  openMileage,
  problem,
  renderApp,
  save,
  type Vehicle,
} from './helpers';

const url = `/fleet/${golf.id}`;
const withStatus = (status: Vehicle['status'], more: Partial<Vehicle> = {}): Vehicle => ({
  ...golf,
  status,
  ...more,
});
const changed = (text: string) => screen.getByText(text).hasAttribute('data-changed');

test('Status animates after a move', async () => {
  mockApi((c) =>
    c.method === 'POST' ? json(withStatus('IN_SERVICE', { version: 1 })) : json(golf),
  );
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Send to service' }));
  await screen.findByRole('button', { name: 'Return to stock' });
  expect(changed('In service')).toBe(true);
});

test('No animation on load', async () => {
  mockApi(() => json(golf));
  await renderApp(url);
  await screen.findByText('In stock');
  expect(changed('In stock')).toBe(false);
});

test('No animation after a mileage reading', async () => {
  mockApi((c) =>
    c.method === 'POST' ? json({ ...golf, mileageKm: 13000, version: 1 }) : json(golf),
  );
  await renderApp(url);
  fireEvent.change(await openMileage(), { target: { value: '13000' } });
  save();
  await screen.findByText('13,000 km');
  expect(changed('In stock')).toBe(false);
});

test('No animation after a failed move (403)', async () => {
  mockApi((c) => (c.method === 'POST' ? problem(403) : json(golf)));
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Send to service' }));
  await screen.findByRole('alert');
  expect(changed('In stock')).toBe(false);
});

test('No animation after a failed move (409 reloads the vehicle)', async () => {
  let reads = 0;
  mockApi((c) => {
    if (c.method === 'POST') return problem(409);
    return json(reads++ === 0 ? golf : withStatus('IN_SERVICE', { version: 1 }));
  });
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Send to service' }));
  await screen.findByRole('button', { name: 'Return to stock' });
  expect(changed('In service')).toBe(false);
});

test('Status cue clears after a later mileage reading', async () => {
  mockApi((c) => {
    if (c.method !== 'POST') return json(golf);
    return c.path.endsWith('/status')
      ? json(withStatus('IN_SERVICE', { version: 1 }))
      : json(withStatus('IN_SERVICE', { mileageKm: 13000, version: 2 }));
  });
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Send to service' }));
  await screen.findByRole('button', { name: 'Return to stock' });
  expect(changed('In service')).toBe(true);
  fireEvent.change(await openMileage(), { target: { value: '13000' } });
  save();
  await screen.findByText('13,000 km');
  expect(changed('In service')).toBe(false);
});
