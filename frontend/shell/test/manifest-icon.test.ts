import { afterEach, expect, it, vi } from 'vitest';
import { loadManifest } from '../src/manifest';

const fleet = { name: 'fleet', url: 'http://x/mf-manifest.json', route: '/fleet', label: 'Fleet' };

function mockFetch(body: unknown) {
  vi.stubGlobal(
    'fetch',
    vi.fn(async () => new Response(JSON.stringify(body), { status: 200 })),
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

it('Entry icon is kept when it is a string', async () => {
  mockFetch([{ ...fleet, icon: 'car' }]);
  expect(await loadManifest('/remotes.json')).toEqual([{ ...fleet, icon: 'car' }]);
});

it('Non-string icon is dropped and the entry stays valid', async () => {
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  mockFetch([{ ...fleet, icon: 5 }]);
  expect(await loadManifest('/remotes.json')).toEqual([fleet]);
});
