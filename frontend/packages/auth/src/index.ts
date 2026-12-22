import {
  createContext,
  createElement,
  useCallback,
  useMemo,
  useContext,
  useEffect,
  useState,
  type ReactNode,
} from 'react';

export type Tenant = { id: string; name: string; accent?: string; initials?: string };
// tenant is optional so remotes' test doubles of /api/me keep compiling; the gateway always sends it (ADR 0023).
export type User = { username: string; name: string; roles: string[]; tenant?: Tenant };
// forbidden: signed in at Keycloak but the gateway refused the account (no or unknown tenant). Do not log in again.
export type AuthState = {
  status: 'loading' | 'signed-in' | 'signed-out' | 'forbidden';
  user: User | null;
  /** Ask /api/me again (after the tenant settings changed); the current user stays shown meanwhile. */
  reload?: () => void;
};

const LOGIN_URL = '/oauth2/authorization/keycloak';
export const RETURN_TO_KEY = 'erp.auth.returnTo';

const AuthContext = createContext<AuthState>({ status: 'loading', user: null });

export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>({ status: 'loading', user: null });
  const [version, setVersion] = useState(0);
  useEffect(() => {
    let live = true;
    const set = (s: AuthState) => live && setState(s);
    fetch('/api/me', { credentials: 'same-origin' })
      .then(async (res) =>
        res.ok
          ? set({ status: 'signed-in', user: (await res.json()) as User })
          : set({ status: res.status === 403 ? 'forbidden' : 'signed-out', user: null }),
      )
      .catch(() => set({ status: 'signed-out', user: null }));
    return () => {
      live = false;
    };
  }, [version]);
  const reload = useCallback(() => setVersion((v) => v + 1), []);
  const value = useMemo(() => ({ ...state, reload }), [state, reload]);
  return createElement(AuthContext.Provider, { value }, children);
}

export const useUser = (): AuthState => useContext(AuthContext);

export function hasRole(user: User | null | undefined, ...roles: string[]): boolean {
  return !!user && (user.roles.includes('admin') || roles.some((r) => user.roles.includes(r)));
}

function xsrfToken(): string {
  const raw = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/)?.[1] ?? '';
  try {
    return decodeURIComponent(raw);
  } catch {
    return raw;
  }
}

export async function apiFetch(
  input: RequestInfo | URL,
  init: RequestInit = {},
): Promise<Response> {
  const method = (init.method ?? (input instanceof Request ? input.method : 'GET')).toUpperCase();
  const headers = new Headers(
    init.headers ?? (input instanceof Request ? input.headers : undefined),
  );
  if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) headers.set('X-XSRF-TOKEN', xsrfToken());
  const res = await fetch(input, { ...init, headers, credentials: 'same-origin' });
  if (res.status === 401) login();
  return res;
}

export function login(returnTo: string = location.pathname + location.search): void {
  try {
    if (
      new URL(returnTo, location.origin).origin === location.origin &&
      !/^[/\\]{2}|^\/\\/.test(returnTo)
    ) {
      sessionStorage.setItem(RETURN_TO_KEY, returnTo);
    }
  } catch {
    // unparsable target: skip it
  }
  location.assign(LOGIN_URL);
}

export function logout(): void {
  const form = document.createElement('form');
  form.method = 'post';
  form.action = '/logout';
  const csrf = document.createElement('input');
  csrf.type = 'hidden';
  csrf.name = '_csrf';
  csrf.value = xsrfToken();
  form.append(csrf);
  document.body.append(form);
  form.submit();
}
