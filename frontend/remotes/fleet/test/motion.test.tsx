// Contract: `src/list-cache.ts` (clearListCache, called in setup.ts) and `src/motion.ts` (`useReducedMotion`).
// Seeded detail: opening a vehicle from the list shows the row's data at once (write actions disabled until
// getVehicle resolves). The list shows its last page for the same status|page on remount, then refetches.
import { act, fireEvent, renderHook, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { useReducedMotion } from '../src/motion.ts';
import {
  deferred,
  golf,
  json,
  mockApi,
  page,
  passat,
  problem,
  renderApp,
  type Vehicle,
} from './helpers';

const detailPath = `/api/fleet/vehicles/${golf.id}`;

afterEach(() => {
  delete (window as { matchMedia?: unknown }).matchMedia;
});

test('Detail shows the row at once', async () => {
  const slow = deferred<Response>();
  mockApi((c) => (c.path === detailPath ? slow.promise : json(page([golf]))));
  await renderApp('/fleet');
  fireEvent.click(await screen.findByRole('link', { name: golf.vin }));
  expect(await screen.findByText(golf.vin)).toBeTruthy();
  expect(screen.getByRole('heading', { name: /Volkswagen Golf/ })).toBeTruthy();
  expect(screen.getByText('In stock')).toBeTruthy();
  const send = screen.getByRole<HTMLButtonElement>('button', { name: 'Send to service' });
  expect(send.disabled).toBe(true);
  expect(screen.getByRole<HTMLButtonElement>('button', { name: 'Record mileage' }).disabled).toBe(
    true,
  );
  slow.resolve(json(golf));
});

test('Detail refreshes', async () => {
  const slow = deferred<Response>();
  mockApi((c) => (c.path === detailPath ? slow.promise : json(page([golf]))));
  await renderApp('/fleet');
  fireEvent.click(await screen.findByRole('link', { name: golf.vin }));
  await screen.findByRole('button', { name: 'Send to service' });
  const newer: Vehicle = { ...golf, model: 'Golf GTI', mileageKm: 13000, version: 3 };
  await act(async () => slow.resolve(json(newer)));
  expect(await screen.findByRole('heading', { name: /Golf GTI/ })).toBeTruthy();
  await waitFor(() =>
    expect(
      screen.getByRole<HTMLButtonElement>('button', { name: 'Send to service' }).disabled,
    ).toBe(false),
  );
  expect(screen.getByRole<HTMLButtonElement>('button', { name: 'Record mileage' }).disabled).toBe(
    false,
  );
});

test('Vehicle not on the list page (direct URL)', async () => {
  mockApi(() => json(golf));
  await renderApp(`/fleet/${golf.id}`);
  expect(await screen.findByText(golf.vin)).toBeTruthy();
  expect(screen.queryByRole('alert')).toBeNull();
  expect(
    (await screen.findByRole<HTMLButtonElement>('button', { name: 'Send to service' })).disabled,
  ).toBe(false);
});

test('List shows the last page at once', async () => {
  const slow = deferred<Response>();
  let n = 0;
  mockApi(() => (++n === 1 ? json(page([golf])) : slow.promise));
  const first = await renderApp('/fleet');
  await screen.findByRole('link', { name: golf.vin });
  first.unmount();
  await renderApp('/fleet');
  expect(screen.getByRole('link', { name: golf.vin })).toBeTruthy();
  await act(async () => slow.resolve(json(page([passat]))));
  expect(await screen.findByRole('link', { name: passat.vin })).toBeTruthy();
  expect(screen.queryByRole('link', { name: golf.vin })).toBeNull();
});

test('Refresh fails', async () => {
  const slow = deferred<Response>();
  let n = 0;
  mockApi(() => (++n === 1 ? json(page([golf])) : slow.promise));
  const first = await renderApp('/fleet');
  await screen.findByRole('link', { name: golf.vin });
  first.unmount();
  await renderApp('/fleet');
  expect(screen.getByRole('link', { name: golf.vin })).toBeTruthy();
  await act(async () => slow.resolve(problem(500)));
  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Retry' })).toBeTruthy();
});

test('useReducedMotion is false without matchMedia', () => {
  expect(window.matchMedia).toBeUndefined();
  const { result } = renderHook(() => useReducedMotion());
  expect(result.current).toBe(false);
});

test('useReducedMotion follows matchMedia', () => {
  const listeners = new Set<() => void>();
  const mql = {
    matches: true,
    media: '(prefers-reduced-motion: reduce)',
    addEventListener: (_: string, l: () => void) => listeners.add(l),
    removeEventListener: (_: string, l: () => void) => listeners.delete(l),
  };
  window.matchMedia = (() => mql) as unknown as typeof window.matchMedia;
  const { result } = renderHook(() => useReducedMotion());
  expect(result.current).toBe(true);
  act(() => {
    mql.matches = false;
    listeners.forEach((l) => l());
  });
  expect(result.current).toBe(false);
});
