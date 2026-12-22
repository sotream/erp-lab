// Spec frontend-shell: "Tenant branding" and "Tenant settings screen". /api/me and the tenant API are stubbed.
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { choose } from '@erp/ui/testing';

vi.mock('../src/manifest', () => ({
  loadManifest: vi.fn(async () => [
    { name: 'fleet', url: 'http://x/m.json', route: '/fleet', label: 'Fleet' },
  ]),
}));
vi.mock('../src/remotes', () => ({
  registerManifestRemotes: vi.fn(),
  loadRemoteComponent: vi.fn(),
}));

import App from '../src/App';

type Tenant = { id: string; name: string; accent?: string; initials?: string };
const acme: Tenant = { id: 'acme', name: 'Acme Leasing', accent: 'ocean', initials: 'AC' };
const admin = (tenant: Tenant = acme) => ({
  username: 'admin',
  name: 'Ada Admin',
  roles: ['admin'],
  tenant,
});
const sales = { username: 's', name: 'Sam Sales', roles: ['sales'], tenant: acme };

const calls: { url: string; init?: RequestInit }[] = [];
let me: unknown;
let putStatus = 200;

beforeEach(() => {
  calls.length = 0;
  putStatus = 200;
  delete document.documentElement.dataset.accent;
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: unknown, init?: RequestInit) => {
      const url = String(input);
      calls.push({ url, init });
      if (url.includes('/api/tenants/') && init?.method === 'PUT') {
        if (putStatus !== 200) return new Response(null, { status: putStatus });
        const b = JSON.parse(String(init.body)) as Tenant;
        me = {
          ...(me as object),
          tenant: { ...b, id: 'acme', initials: b.initials?.toUpperCase() },
        };
        return Response.json((me as { tenant: Tenant }).tenant);
      }
      if (url.includes('/api/me')) return Response.json(me);
      return new Response('not stubbed', { status: 404 });
    }),
  );
});
afterEach(() => vi.unstubAllGlobals());

async function open(path: string, user: unknown) {
  me = user;
  window.history.pushState({}, '', path);
  render(<App />);
  await screen.findByRole('banner');
  await screen.findByTestId('tenant-name');
  await screen.findByRole('link', { name: 'Fleet' }); // the manifest has loaded
}

const brandMark = () => document.querySelector('.brand-mark') as HTMLElement;

it('Accent and initials from the tenant', async () => {
  await open('/', admin());
  expect(document.documentElement.dataset.accent).toBe('ocean');
  expect(brandMark().textContent).toBe('AC');
});

it('Missing or unknown accent falls back to the default', async () => {
  await open('/', admin({ id: 'acme', name: 'Acme Leasing', accent: 'neon' }));
  expect(document.documentElement.dataset.accent).toBeUndefined();
  expect(brandMark().textContent).toBe('');
  expect(brandMark().querySelector('svg')).not.toBeNull();
});

it('Branding sets no inline style and no style element', async () => {
  await open('/', admin());
  expect(document.documentElement.getAttribute('style')).toBeNull();
  expect(brandMark().getAttribute('style')).toBeNull();
  expect(document.querySelector('style')).toBeNull();
});

it('Admin sees the Settings link and the filled form', async () => {
  await open('/settings', admin());
  const nav = screen.getByRole('navigation', { name: 'Modules' });
  expect(within(nav).getByRole('link', { name: 'Settings' })).toBeTruthy();
  expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('Tenant settings');
  expect((screen.getByRole('textbox', { name: 'Name' }) as HTMLInputElement).value).toBe(
    'Acme Leasing',
  );
  expect(screen.getByRole('combobox', { name: 'Accent' }).textContent).toContain('Ocean');
  expect((screen.getByRole('textbox', { name: 'Logo initials' }) as HTMLInputElement).value).toBe(
    'AC',
  );
});

it('Other roles have no Settings link and no page', async () => {
  await open('/settings', sales);
  expect(screen.queryByRole('link', { name: 'Settings' })).toBeNull();
  expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('Page not found');
});

it('Save applies the look at once', async () => {
  await open('/settings', admin());
  fireEvent.change(screen.getByRole('textbox', { name: 'Name' }), {
    target: { value: 'Acme Cars' },
  });
  await choose(screen.getByRole('combobox', { name: 'Accent' }), 'Forest');
  fireEvent.change(screen.getByRole('textbox', { name: 'Logo initials' }), {
    target: { value: 'ab' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Save' }));
  await waitFor(() => expect(screen.getByRole('status').textContent).toBe('Settings saved'));
  const put = calls.find((c) => c.init?.method === 'PUT')!;
  expect(put.url).toBe('/api/tenants/acme');
  expect(JSON.parse(String(put.init!.body))).toEqual({
    name: 'Acme Cars',
    accent: 'forest',
    initials: 'ab',
  });
  await waitFor(() => expect(document.documentElement.dataset.accent).toBe('forest'));
  expect(brandMark().textContent).toBe('AB');
  expect(screen.getByTestId('tenant-name').textContent).toBe('Acme Cars');
});

it('Server rejection is shown and the typed values stay', async () => {
  putStatus = 403;
  await open('/settings', admin());
  fireEvent.change(screen.getByRole('textbox', { name: 'Name' }), { target: { value: 'Mine' } });
  fireEvent.click(screen.getByRole('button', { name: 'Save' }));
  await waitFor(() => expect(screen.getByRole('alert').textContent).toMatch(/not saved/i));
  expect((screen.getByRole('textbox', { name: 'Name' }) as HTMLInputElement).value).toBe('Mine');
});

it('Field errors send nothing', async () => {
  await open('/settings', admin());
  fireEvent.change(screen.getByRole('textbox', { name: 'Name' }), { target: { value: '  ' } });
  fireEvent.change(screen.getByRole('textbox', { name: 'Logo initials' }), {
    target: { value: 'A-' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Save' }));
  const name = screen.getByRole('textbox', { name: 'Name' });
  expect(name.getAttribute('aria-invalid')).toBe('true');
  expect(document.getElementById(name.getAttribute('aria-describedby')!)!.textContent).toMatch(
    /name/i,
  );
  expect(screen.getByRole('textbox', { name: 'Logo initials' }).getAttribute('aria-invalid')).toBe(
    'true',
  );
  expect(calls.some((c) => c.init?.method === 'PUT')).toBe(false);
});
