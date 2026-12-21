import { render, screen, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';

const state = vi.hoisted(() => ({ entries: [] as unknown[] }));

vi.mock('../src/manifest', () => ({ loadManifest: vi.fn(async () => state.entries) }));
vi.mock('../src/remotes', () => ({
  registerManifestRemotes: vi.fn(),
  loadRemoteComponent: vi.fn(async () => () => <p>Remote content</p>),
}));

import App from '../src/App';

const base = { url: 'http://x/mf-manifest.json', route: '/fleet' };

async function open(entries: unknown[]) {
  state.entries = entries;
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: unknown) =>
      String(input).includes('/api/me')
        ? Response.json({ username: 'fleet', name: 'Fleet Manager', roles: ['fleet-manager'] })
        : new Response('not stubbed', { status: 404 }),
    ),
  );
  window.history.pushState({}, '', '/');
  render(<App />);
  await screen.findByRole('banner');
}

afterEach(() => vi.unstubAllGlobals());

it('Icon from the manifest', async () => {
  await open([{ ...base, name: 'fleet', label: 'Fleet', icon: 'car' }]);
  const link = await within(screen.getByRole('navigation', { name: 'Modules' })).findByRole(
    'link',
    { name: 'Fleet' },
  );
  expect(link.querySelector('svg')).not.toBeNull();
});

it('Unknown or bad icon', async () => {
  await open([
    { ...base, name: 'fleet', label: 'Fleet', icon: 'rocket' },
    { ...base, name: 'billing', route: '/billing', label: 'Billing', icon: 5 },
  ]);
  const nav = screen.getByRole('navigation', { name: 'Modules' });
  for (const name of ['Fleet', 'Billing']) {
    const link = await within(nav).findByRole('link', { name });
    expect(link.querySelector('svg')).toBeNull();
  }
});

it('Sign out has an icon', async () => {
  await open([{ ...base, name: 'fleet', label: 'Fleet' }]);
  const button = await within(screen.getByRole('banner')).findByRole('button', {
    name: 'Sign out',
  });
  expect(button.querySelector('svg')).not.toBeNull();
});
