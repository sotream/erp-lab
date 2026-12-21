import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { StrictMode } from 'react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { RETURN_TO_KEY } from '@erp/auth';
import type { RemoteEntry } from '../src/manifest';

const fleet: RemoteEntry = {
  name: 'fleet',
  url: 'http://x/mf-manifest.json',
  route: '/fleet',
  label: 'Fleet',
};
const billing: RemoteEntry = {
  name: 'billing',
  url: 'http://x/b.json',
  route: '/billing',
  label: 'Billing',
};

const state = vi.hoisted(() => ({
  entries: [] as unknown[],
  remote: 'ok' as 'ok' | 'throws' | 'rejects',
}));

vi.mock('../src/manifest', () => ({ loadManifest: vi.fn(async () => state.entries) }));
vi.mock('../src/remotes', () => ({
  registerManifestRemotes: vi.fn(),
  loadRemoteComponent: vi.fn(async (entry: { name: string }) => {
    if (entry.name === 'billing') return () => <p>Billing remote</p>;
    if (state.remote === 'rejects') throw new Error('network');
    return () => {
      if (state.remote === 'throws') throw new Error('boom');
      return <p>Fleet remote content</p>;
    };
  }),
}));

// login/logout navigate the browser; jsdom cannot, so they are spies. AuthProvider stays real and asks fetch.
const auth = vi.hoisted(() => ({ login: vi.fn(), logout: vi.fn() }));
vi.mock('@erp/auth', async (orig) => ({
  ...(await orig<typeof import('@erp/auth')>()),
  login: auth.login,
  logout: auth.logout,
}));

import App from '../src/App';

type Me =
  | { username: string; name: string; roles: string[]; tenant?: { id: string; name: string } }
  | 401
  | 403
  | 'pending';
const fleetUser = { username: 'fleet', name: 'Fleet Manager', roles: ['fleet-manager'] };

function stubMe(me: Me) {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: unknown) => {
      if (String(input).includes('/api/me')) {
        if (me === 'pending') return new Promise(() => {});
        return me === 401 || me === 403 ? new Response(null, { status: me }) : Response.json(me);
      }
      return new Response('not stubbed', { status: 404 });
    }),
  );
}

async function open(path: string, entries: RemoteEntry[] = [], me: Me = fleetUser) {
  state.entries = entries;
  stubMe(me);
  window.history.pushState({}, '', path);
  render(<App />);
  // wait for manifest to settle: either nav links or empty state or a page
  await screen.findByRole('banner');
}

afterEach(() => vi.unstubAllGlobals());

beforeEach(() => {
  state.remote = 'ok';
  sessionStorage.clear();
  auth.login.mockReset();
  auth.logout.mockReset();
  vi.spyOn(console, 'error').mockImplementation(() => {});
});

it('Home page', async () => {
  await open('/', [fleet]);
  const header = screen.getByRole('banner');
  expect(within(header).getByRole('link', { name: 'erp-lab' }).getAttribute('href')).toBe('/');
  expect(screen.getByRole('navigation', { name: 'Modules' })).toBeTruthy();
  expect(screen.getByRole('main')).toBeTruthy();
});

it('Manifest with one remote', async () => {
  await open('/', [fleet]);
  const link = await within(screen.getByRole('navigation', { name: 'Modules' })).findByRole(
    'link',
    { name: 'Fleet' },
  );
  expect(link.getAttribute('href')).toBe('/fleet');
  // Overview, then one link per module
  expect(
    within(screen.getByRole('navigation', { name: 'Modules' })).getAllByRole('link'),
  ).toHaveLength(2);
});

it('Navigation shows one link per manifest entry', async () => {
  await open('/', [fleet, billing]);
  const nav = screen.getByRole('navigation', { name: 'Modules' });
  expect(await within(nav).findByRole('link', { name: 'Fleet' })).toBeTruthy();
  expect(within(nav).getByRole('link', { name: 'Billing' }).getAttribute('href')).toBe('/billing');
});

it('Empty manifest', async () => {
  await open('/', []);
  expect(await screen.findByText('No modules installed')).toBeTruthy();
  expect(
    within(screen.getByRole('navigation', { name: 'Modules' })).queryAllByRole('link'),
  ).toHaveLength(0);
});

it('Direct load of a deep route', async () => {
  await open('/fleet', [fleet]);
  expect(await screen.findByText('Fleet remote content')).toBeTruthy();
  expect(screen.getByRole('banner')).toBeTruthy();
});

it('Sub-path of a remote route', async () => {
  await open('/fleet/vehicles/1', [fleet]);
  expect(await screen.findByText(/Fleet remote/)).toBeTruthy();
  expect(screen.queryByText('Page not found')).toBeNull();
});

it('Remote URL unreachable: rejected load shows fallback, header and nav usable', async () => {
  state.remote = 'rejects';
  await open('/fleet', [fleet]);
  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(screen.getByRole('link', { name: 'erp-lab' })).toBeTruthy();
  expect(
    within(screen.getByRole('navigation', { name: 'Modules' })).getByRole('link', {
      name: 'Fleet',
    }),
  ).toBeTruthy();
});

it('Remote render error shows fallback', async () => {
  state.remote = 'throws';
  await open('/fleet', [fleet]);
  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(screen.getByRole('navigation', { name: 'Modules' })).toBeTruthy();
});

it('Navigate away from a failed remote', async () => {
  state.remote = 'rejects';
  await open('/fleet', [fleet]);
  await screen.findByRole('alert');
  fireEvent.click(screen.getByRole('link', { name: 'erp-lab' }));
  expect(screen.queryByRole('heading', { name: 'Module unavailable' })).toBeNull();
  expect(screen.getByRole('main')).toBeTruthy();
});

it('Unknown route', async () => {
  await open('/no-such-page', [fleet]);
  expect(await screen.findByText('Page not found')).toBeTruthy();
  expect(screen.getByRole('navigation', { name: 'Modules' })).toBeTruthy();
});

it('failed remote does not affect another remote route', async () => {
  state.remote = 'rejects';
  await open('/fleet', [fleet, billing]);
  await screen.findByRole('alert');
  fireEvent.click(
    within(screen.getByRole('navigation', { name: 'Modules' })).getByRole('link', {
      name: 'Billing',
    }),
  );
  expect(await screen.findByText('Billing remote')).toBeTruthy();
  expect(screen.queryByRole('heading', { name: 'Module unavailable' })).toBeNull();
});

const accountantOnly: RemoteEntry & { roles: string[] } = {
  ...billing,
  roles: ['accountant'],
};

it('Deep link while signed out', async () => {
  await open('/fleet/abc', [fleet], 401);
  await waitFor(() => expect(auth.login).toHaveBeenCalledTimes(1));
  expect(screen.queryByText('Fleet remote content')).toBeNull();
});

it('Header shows the tenant name', async () => {
  await open('/', [fleet], { ...fleetUser, tenant: { id: 'beta', name: 'Beta Fleet' } });
  expect((await screen.findByTestId('tenant-name')).textContent).toBe('Beta Fleet');
});

it('Account without a tenant gets a message, not a login loop', async () => {
  state.entries = [fleet];
  stubMe(403);
  render(<App />);
  expect(await screen.findByRole('heading', { name: 'No access' })).toBeTruthy();
  expect(screen.getByRole('alert').textContent).toMatch(/not assigned to a tenant/);
  expect(auth.login).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: /sign out/i }));
  expect(auth.logout).toHaveBeenCalledTimes(1);
});

it('Loading state while /api/me is pending', async () => {
  await open('/fleet', [fleet], 'pending');
  expect(screen.getByText('Loading…')).toBeTruthy();
  expect(screen.queryByText('Fleet remote content')).toBeNull();
  expect(auth.login).not.toHaveBeenCalled();
});

it('Return to the stored path after login', async () => {
  sessionStorage.setItem(RETURN_TO_KEY, '/fleet/abc');
  await open('/', [fleet]);
  expect(await screen.findByText('Fleet remote content')).toBeTruthy();
  expect(window.location.pathname).toBe('/fleet/abc');
  expect(sessionStorage.getItem(RETURN_TO_KEY)).toBeNull();
});

it.each(['//evil.example', '/\\evil.example', 'https://evil.example/x'])(
  'Unsafe return path ignored: %s',
  async (target) => {
    sessionStorage.setItem(RETURN_TO_KEY, target);
    await open('/', [fleet]);
    expect(await screen.findByText('Select a module')).toBeTruthy();
    expect(window.location.pathname).toBe('/');
    expect(sessionStorage.getItem(RETURN_TO_KEY)).toBeNull();
  },
);

it('Sign-in does not loop', async () => {
  await open('/?login=ok', [fleet], 401);
  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Sign-in failed' })).toBeTruthy();
  expect(auth.login).not.toHaveBeenCalled();
  expect(window.location.search).toBe('');
  fireEvent.click(screen.getByRole('button', { name: /retry/i }));
  expect(auth.login).toHaveBeenCalledTimes(1);
});

it('Failed sign-in reported', async () => {
  await open('/fleet?login=failed', [fleet], 401);
  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Sign-in failed' })).toBeTruthy();
  expect(auth.login).not.toHaveBeenCalled();
  expect(window.location.search).toBe('');
  fireEvent.click(screen.getByRole('button', { name: /retry/i }));
  expect(auth.login).toHaveBeenCalledTimes(1);
});

it('Signed out without a marker always goes to login', async () => {
  await open('/', [fleet], 401);
  await waitFor(() => expect(auth.login).toHaveBeenCalledTimes(1));
  expect(screen.queryByRole('alert')).toBeNull();
});

it.each(['failed', 'ok'])('Marker while signed in: login=%s', async (marker) => {
  await open(`/?login=${marker}`, [fleet]);
  expect(await screen.findByText('Select a module')).toBeTruthy();
  expect(screen.queryByRole('alert')).toBeNull();
  expect(window.location.search).toBe('');
  expect(auth.login).not.toHaveBeenCalled();
});

it('Marker is removed with replace, not pushed', async () => {
  const before = window.history.length;
  await open('/?login=ok', [fleet]);
  await screen.findByText('Select a module');
  expect(window.location.search).toBe('');
  expect(window.history.length).toBe(before + 1); // only the test's own pushState
});

it('Markers are read once: StrictMode double effects still show the failure', async () => {
  state.entries = [];
  stubMe(401);
  window.history.pushState({}, '', '/?login=failed');
  render(
    <StrictMode>
      <App />
    </StrictMode>,
  );
  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(auth.login).not.toHaveBeenCalled();
  expect(window.location.search).toBe('');
});

it('Restored from the back-forward cache while signed out calls login', async () => {
  await open('/', [fleet], 401);
  await waitFor(() => expect(auth.login).toHaveBeenCalledTimes(1));
  auth.login.mockReset();
  const ev = new Event('pageshow');
  Object.defineProperty(ev, 'persisted', { value: true });
  window.dispatchEvent(ev);
  await waitFor(() => expect(auth.login).toHaveBeenCalledTimes(1));
});

it('pageshow without persisted does nothing', async () => {
  await open('/?login=failed', [fleet], 401);
  await screen.findByRole('alert');
  const ev = new Event('pageshow');
  Object.defineProperty(ev, 'persisted', { value: false });
  window.dispatchEvent(ev);
  expect(auth.login).not.toHaveBeenCalled();
});

it('pageshow persisted while signed in does nothing', async () => {
  await open('/', [fleet]);
  await screen.findByText('Select a module');
  const ev = new Event('pageshow');
  Object.defineProperty(ev, 'persisted', { value: true });
  window.dispatchEvent(ev);
  expect(auth.login).not.toHaveBeenCalled();
});

it('Header shows the user', async () => {
  await open('/', [fleet]);
  const header = screen.getByRole('banner');
  expect(await within(header).findByText('Fleet Manager')).toBeTruthy();
  expect(within(header).getByRole('button', { name: 'Sign out' })).toBeTruthy();
});

it('Sign out', async () => {
  await open('/', [fleet]);
  fireEvent.click(
    await within(screen.getByRole('banner')).findByRole('button', { name: 'Sign out' }),
  );
  expect(auth.logout).toHaveBeenCalledTimes(1);
});

it('Module hidden by role', async () => {
  const sales = { username: 'sales', name: 'Sales', roles: ['sales'] };
  await open('/billing', [fleet, accountantOnly], sales);
  expect(await screen.findByText('Page not found')).toBeTruthy();
  const nav = screen.getByRole('navigation', { name: 'Modules' });
  expect(within(nav).getByRole('link', { name: 'Fleet' })).toBeTruthy();
  expect(within(nav).queryByRole('link', { name: 'Billing' })).toBeNull();
  expect(screen.queryByText('Billing remote')).toBeNull();
});

it('Entry without roles is shown to every signed-in user', async () => {
  await open('/', [fleet], { username: 'sales', name: 'Sales', roles: ['sales'] });
  expect(
    await within(screen.getByRole('navigation', { name: 'Modules' })).findByRole('link', {
      name: 'Fleet',
    }),
  ).toBeTruthy();
});

it('Admin sees everything', async () => {
  const admin = { username: 'admin', name: 'Admin', roles: ['admin'] };
  await open('/billing', [fleet, accountantOnly], admin);
  expect(await screen.findByText('Billing remote')).toBeTruthy();
  expect(
    within(screen.getByRole('navigation', { name: 'Modules' })).getByRole('link', {
      name: 'Billing',
    }),
  ).toBeTruthy();
});

it('Mark in the header', async () => {
  await open('/', [fleet]);
  const link = within(screen.getByRole('banner')).getByRole('link', { name: 'erp-lab' });
  const mark = link.querySelector('svg.logo');
  expect(mark).toBeTruthy();
  expect(mark?.getAttribute('aria-hidden')).toBe('true');
});

it('Header shows the user with a role chip and a breadcrumb for the open module', async () => {
  await open('/fleet', [fleet]);
  expect(screen.getByText('Fleet manager')).toBeTruthy();
  const crumbs = screen.getByRole('navigation', { name: 'Breadcrumb' });
  expect(await within(crumbs).findByRole('link', { name: 'Home' })).toBeTruthy();
  expect(within(crumbs).getByRole('link', { name: 'Fleet' }).getAttribute('aria-current')).toBe(
    'page',
  );
});

it('Sidebar collapses, keeps link names and remembers the choice', async () => {
  localStorage.clear();
  await open('/', [fleet]);
  const toggle = screen.getByRole('button', { name: 'Collapse menu' });
  expect(toggle.getAttribute('aria-expanded')).toBe('true');
  fireEvent.click(toggle);
  expect(screen.getByRole('button', { name: 'Expand menu' }).getAttribute('aria-expanded')).toBe(
    'false',
  );
  expect(
    await within(screen.getByRole('navigation', { name: 'Modules' })).findByRole('link', {
      name: 'Fleet',
    }),
  ).toBeTruthy();
  expect(localStorage.getItem('erp.nav.collapsed')).toBe('1');
  localStorage.clear();
});

it('Header search sends the query to the customer list; the theme button toggles and saves', async () => {
  const customers: RemoteEntry = {
    ...fleet,
    name: 'customers',
    route: '/customers',
    label: 'Customers',
  };
  localStorage.clear();
  await open('/', [fleet, customers]);
  const box = await screen.findByRole('searchbox', { name: 'Find a customer' });
  fireEvent.change(box, { target: { value: 'Olena K' } });
  fireEvent.submit(box.closest('form')!);
  await waitFor(() =>
    expect(window.location.pathname + window.location.search).toBe('/customers?q=Olena%20K'),
  );
  const toggle = screen.getByRole('button', { name: 'Toggle dark mode' });
  const before = document.documentElement.dataset.theme;
  fireEvent.click(toggle);
  const after = before === 'dark' ? 'light' : 'dark';
  expect(document.documentElement.dataset.theme).toBe(after);
  expect(localStorage.getItem('erp.theme')).toBe(after);
  expect(toggle.getAttribute('aria-pressed')).toBe(String(after === 'dark'));
  localStorage.clear();
});
