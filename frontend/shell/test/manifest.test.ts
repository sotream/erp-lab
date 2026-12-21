import { afterEach, beforeEach, expect, it, vi, type Mock } from 'vitest';
import { loadManifest } from '../src/manifest';

const fleet = { name: 'fleet', url: 'http://x/mf-manifest.json', route: '/fleet', label: 'Fleet' };

function mockFetch(body: unknown, status = 200) {
  vi.stubGlobal(
    'fetch',
    vi.fn(
      async () => new Response(typeof body === 'string' ? body : JSON.stringify(body), { status }),
    ),
  );
}

let logged: Mock<(...a: unknown[]) => void>;
beforeEach(() => {
  logged = vi.fn<(...a: unknown[]) => void>();
  vi.spyOn(console, 'error').mockImplementation(logged);
  vi.spyOn(console, 'warn').mockImplementation(logged);
  vi.spyOn(console, 'log').mockImplementation(logged);
});
afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

it('Manifest with one remote', async () => {
  mockFetch([fleet]);
  expect(await loadManifest('/remotes.json')).toEqual([fleet]);
});

it('Invalid manifest: missing (404)', async () => {
  mockFetch('not found', 404);
  expect(await loadManifest('/remotes.json')).toEqual([]);
  expect(logged).toHaveBeenCalled();
});

it('Invalid manifest: not a JSON array', async () => {
  mockFetch({ name: 'fleet' });
  expect(await loadManifest('/remotes.json')).toEqual([]);
  expect(logged).toHaveBeenCalled();
});

it('Invalid manifest: not JSON at all', async () => {
  mockFetch('<html>');
  expect(await loadManifest('/remotes.json')).toEqual([]);
  expect(logged).toHaveBeenCalled();
});

it('Invalid or duplicate entry: all bad entries dropped and logged', async () => {
  const bad = [
    { name: 'a', route: '/a', label: 'A' }, // no url
    { ...fleet, name: 'b', route: '/' },
    { ...fleet, name: 'c', route: 'c' }, // no leading slash
    { ...fleet, name: 'd', route: '/d', label: '' }, // empty string
    { ...fleet, name: 'fleet', route: '/other' }, // duplicate name
    { ...fleet, name: 'other', route: '/fleet' }, // duplicate route
  ];
  mockFetch([fleet, ...bad]);
  expect(await loadManifest('/remotes.json')).toEqual([fleet]);
  expect(logged.mock.calls.length).toBeGreaterThanOrEqual(bad.length);
});

it('Entry roles are kept', async () => {
  mockFetch([{ ...fleet, roles: ['fleet-manager', 'admin'] }]);
  expect(await loadManifest('/remotes.json')).toEqual([
    { ...fleet, roles: ['fleet-manager', 'admin'] },
  ]);
});

it('Unknown role makes the entry invalid and dropped', async () => {
  mockFetch([{ ...fleet, roles: ['superuser'] }]);
  expect(await loadManifest('/remotes.json')).toEqual([]);
});

it.each(['sales', 'credit-officer', 'fleet-manager', 'accountant', 'admin'])(
  'Entry with role %s is kept',
  async (role) => {
    mockFetch([{ ...fleet, roles: [role] }]);
    expect(await loadManifest('/remotes.json')).toEqual([{ ...fleet, roles: [role] }]);
  },
);

it('Home card fields: description and a same-origin count are kept', async () => {
  const entry = {
    ...fleet,
    description: 'Vehicles',
    count: { url: '/api/fleet/vehicles?size=1', label: 'vehicles' },
  };
  mockFetch([entry]);
  expect(await loadManifest('/remotes.json')).toEqual([entry]);
});

it('A count that leaves the app is dropped with its entry', async () => {
  mockFetch([{ ...fleet, count: { url: '//evil.example/x', label: 'x' } }]);
  expect(await loadManifest('/remotes.json')).toEqual([]);
});
