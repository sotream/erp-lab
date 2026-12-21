import { render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider, apiFetch, hasRole, login, logout, useUser } from '../src/index.ts';

const ORIGIN = 'http://shell.test';
const LOGIN_URL = '/oauth2/authorization/keycloak';

let assign: ReturnType<typeof vi.fn>;
let fetchMock: ReturnType<typeof vi.fn>;

// ponytail: assumes implementation navigates via the global `location.assign(...)`, as design D5 says.
function stubLocation(pathname = '/fleet/42', search = '') {
  assign = vi.fn();
  vi.stubGlobal('location', {
    origin: ORIGIN,
    pathname,
    search,
    hash: '',
    href: ORIGIN + pathname + search,
    assign,
  });
}

function stored(): string {
  return JSON.stringify(Object.values({ ...sessionStorage }));
}

function Probe() {
  const { status, user } = useUser();
  return (
    <p>
      {status}:{user?.username ?? '-'}
    </p>
  );
}

beforeEach(() => {
  stubLocation();
  fetchMock = vi.fn();
  vi.stubGlobal('fetch', fetchMock);
});

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

describe('provider states', () => {
  it('loading while /api/me is pending', () => {
    fetchMock.mockReturnValue(new Promise(() => {}));
    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>,
    );
    expect(screen.getByText('loading:-')).toBeTruthy();
  });

  it('signed-in with the user from /api/me, fetched once', async () => {
    fetchMock.mockResolvedValue(
      json({ username: 'fleet', name: 'Fleet Manager', roles: ['fleet-manager'] }),
    );
    render(
      <AuthProvider>
        <Probe />
        <Probe />
      </AuthProvider>,
    );
    expect((await screen.findAllByText('signed-in:fleet')).length).toBe(2);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(String(fetchMock.mock.calls[0]![0])).toBe('/api/me');
  });

  it('signed-out when /api/me answers 401', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 401 }));
    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>,
    );
    expect(await screen.findByText('signed-out:-')).toBeTruthy();
  });

  it('forbidden when /api/me answers 403 (no tenant)', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 403 }));
    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>,
    );
    expect(await screen.findByText('forbidden:-')).toBeTruthy();
  });
});

describe('hasRole', () => {
  const user = (roles: string[]) => ({ username: 'u', name: 'U', roles });
  it('true when the user holds one of the roles', () => {
    expect(hasRole(user(['sales']), 'accountant', 'sales')).toBe(true);
  });
  it('false when the user holds none of the roles', () => {
    expect(hasRole(user(['sales']), 'accountant')).toBe(false);
  });
  it('admin implies every role', () => {
    expect(hasRole(user(['admin']), 'accountant')).toBe(true);
  });
  it('false without a user', () => {
    expect(hasRole(null, 'sales')).toBe(false);
  });
});

describe('apiFetch', () => {
  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=tok123; path=/';
    fetchMock.mockResolvedValue(json({}));
  });
  const headerOf = (i: number) =>
    new Headers(fetchMock.mock.calls[i]![1]?.headers).get('X-XSRF-TOKEN');

  it.each(['POST', 'PUT', 'PATCH', 'DELETE'])(
    'adds X-XSRF-TOKEN from the cookie on %s',
    async (method) => {
      await apiFetch('/api/fleet/vehicles', { method });
      expect(headerOf(0)).toBe('tok123');
    },
  );

  it.each(['GET', 'HEAD'])('does not add X-XSRF-TOKEN on %s', async (method) => {
    await apiFetch('/api/fleet/vehicles', { method });
    expect(headerOf(0)).toBeNull();
  });

  it('does not add X-XSRF-TOKEN on a default (GET) call', async () => {
    await apiFetch('/api/fleet/vehicles');
    expect(headerOf(0)).toBeNull();
  });

  it('sends credentials same-origin', async () => {
    await apiFetch('/api/fleet/vehicles');
    expect(fetchMock.mock.calls[0]![1]?.credentials).toBe('same-origin');
  });

  it('keeps caller headers alongside the CSRF header', async () => {
    await apiFetch('/api/x', { method: 'POST', headers: { 'Content-Type': 'application/json' } });
    const h = new Headers(fetchMock.mock.calls[0]![1]?.headers);
    expect(h.get('Content-Type')).toBe('application/json');
    expect(h.get('X-XSRF-TOKEN')).toBe('tok123');
  });

  it('401 triggers login with the current path as return target', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 401 }));
    await apiFetch('/api/fleet/vehicles');
    expect(assign).toHaveBeenCalledWith(LOGIN_URL);
    expect(stored()).toContain('/fleet/42');
  });

  it('non-401 errors do not trigger login', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 403 }));
    await apiFetch('/api/fleet/vehicles');
    expect(assign).not.toHaveBeenCalled();
  });
});

describe('login returnTo', () => {
  it('stores a same-origin path and goes to Keycloak login', () => {
    login('/fleet/42?tab=a');
    expect(stored()).toContain('/fleet/42?tab=a');
    expect(assign).toHaveBeenCalledWith(LOGIN_URL);
  });

  it('defaults to the current path', () => {
    login();
    expect(stored()).toContain('/fleet/42');
  });

  it.each([
    '//evil.example',
    '/\\evil.example',
    'https://evil.example/x',
    'http://shell.test.evil.example/',
  ])('does not store unsafe returnTo %s', (bad) => {
    login(bad);
    expect(stored()).not.toContain('evil');
    expect(assign).toHaveBeenCalledWith(LOGIN_URL);
  });
});

describe('logout', () => {
  it('submits a form POST /logout with _csrf from the cookie', () => {
    document.cookie = 'XSRF-TOKEN=tok123; path=/';
    const submit = vi.spyOn(HTMLFormElement.prototype, 'submit').mockImplementation(() => {});
    logout();
    expect(submit).toHaveBeenCalledTimes(1);
    const form = submit.mock.contexts[0] as HTMLFormElement;
    expect(form.method.toLowerCase()).toBe('post');
    expect(new URL(form.action).pathname).toBe('/logout');
    const csrf = form.querySelector<HTMLInputElement>('input[name="_csrf"]');
    expect(csrf?.value).toBe('tok123');
    expect(csrf?.type).toBe('hidden');
  });
});
