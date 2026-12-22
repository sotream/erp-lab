import { Component, lazy, Suspense, useEffect, useMemo, useState, type ReactNode } from 'react';
import {
  createBrowserRouter,
  Link,
  NavLink,
  useLocation,
  useNavigate,
  useRoutes,
} from 'react-router';
import { RouterProvider } from 'react-router/dom';
import {
  apiFetch,
  AuthProvider,
  hasRole,
  login,
  logout,
  RETURN_TO_KEY,
  useUser,
  type User,
} from '@erp/auth';
import { Icon, Logo } from '@erp/icons';
import { useScreenTitle } from '@erp/ui';
import { Dashboard } from './Dashboard';
import { Settings, useTenantAccent } from './Settings';
import { applyTheme, initialTheme, type Theme } from './theme';
import { loadManifest, type RemoteEntry } from './manifest';
import { loadRemoteComponent, registerManifestRemotes } from './remotes';

// One h1 per shell screen; `title` differs from `heading` while loading ("Loading: " prefix).
function Screen({
  heading,
  title = heading,
  children,
}: {
  heading: string;
  title?: string;
  children?: ReactNode;
}) {
  const { titleRef } = useScreenTitle(title);
  return (
    <>
      <h1 ref={titleRef}>{heading}</h1>
      {children}
    </>
  );
}

const ROLE_LABEL: Record<string, string> = {
  admin: 'Admin',
  'fleet-manager': 'Fleet manager',
  sales: 'Sales',
  accountant: 'Accountant',
  'credit-officer': 'Credit officer',
};

function BrandGlyph({ initials }: { initials?: string }) {
  return initials ? (
    <span className="brand-initials" aria-hidden="true">
      {initials}
    </span>
  ) : (
    <Logo />
  );
}

function SettingsLink() {
  return (
    <li>
      <NavLink to="/settings">
        <Icon name="settings" />
        <span className="nav-label">Settings</span>
      </NavLink>
    </li>
  );
}

function Unavailable({ label }: { label: string }) {
  return (
    <Screen heading="Module unavailable">
      <p className="state-error" role="alert">
        {label} could not be loaded
      </p>
    </Screen>
  );
}

class Boundary extends Component<{ label: string; children: ReactNode }, { failed: boolean }> {
  override state = { failed: false };
  static getDerivedStateFromError() {
    return { failed: true };
  }
  override render() {
    return this.state.failed ? <Unavailable label={this.props.label} /> : this.props.children;
  }
}

// ponytail: a failed remote load stays cached in this lazy() until page reload; if retry is needed,
// recreate the lazy per visit (key on location).
function remotePage(entry: RemoteEntry) {
  const Remote = lazy(async () => ({ default: await loadRemoteComponent(entry) }));
  return (
    <Boundary key={entry.name} label={entry.label}>
      <Suspense
        fallback={
          <Screen heading={entry.label} title={`Loading: ${entry.label}`}>
            <p role="status">Loading {entry.label}…</p>
          </Screen>
        }
      >
        <Remote />
      </Suspense>
    </Boundary>
  );
}

function Frame({
  home,
  crumbs,
  tools,
  user,
  note,
  collapsed,
  onToggle,
  links,
  children,
}: {
  home: ReactNode;
  crumbs?: ReactNode;
  tools?: ReactNode;
  user?: ReactNode;
  note?: ReactNode;
  links?: ReactNode;
  collapsed: boolean;
  onToggle: () => void;
  children: ReactNode;
}) {
  return (
    <>
      <a
        href="#main"
        className="skip-link"
        onClick={(e) => {
          e.preventDefault();
          const main = document.getElementById('main');
          main?.focus();
          main?.scrollIntoView();
        }}
      >
        Skip to content
      </a>
      <header aria-label="erp-lab" className="side" data-collapsed={collapsed || undefined}>
        {home}
        <nav aria-label="Modules" data-collapsed={collapsed || undefined}>
          {links && (
            <span className="nav-eyebrow" aria-hidden="true">
              Workspace
            </span>
          )}
          <ul>{links}</ul>
          <button
            type="button"
            className="nav-toggle"
            aria-expanded={!collapsed}
            onClick={onToggle}
          >
            <Icon name={collapsed ? 'chevron-right' : 'chevron-left'} />
            <span className="nav-label">{collapsed ? 'Expand menu' : 'Collapse menu'}</span>
          </button>
        </nav>
        {note}
        {user}
      </header>
      <div className="content">
        <div className="bar">
          {crumbs}
          {tools && (
            <div className="tools" role="region" aria-label="Page tools">
              {tools}
            </div>
          )}
        </div>
        <main id="main" tabIndex={-1}>
          {children}
        </main>
      </div>
    </>
  );
}

// Same-origin path only: rejects `//x`, `/\x` and absolute URLs.
const isSafePath = (p: string | null): p is string =>
  !!p && /^\/(?![/\\])/.test(p) && !/[\t\r\n]/.test(p);

function Pages({
  entries,
  counts,
  user,
}: {
  entries: RemoteEntry[];
  counts: Record<string, number>;
  user: User;
}) {
  const routes = useMemo(
    () => [
      {
        path: '/',
        element: entries.length ? (
          <Dashboard user={user} entries={entries} counts={counts} />
        ) : (
          <Screen heading="No modules installed" />
        ),
      },
      ...entries.map((e) => ({ path: `${e.route}/*`, element: remotePage(e) })),
      ...(user.roles.includes('admin') && user.tenant
        ? [{ path: '/settings', element: <Settings tenant={user.tenant} /> }]
        : []),
      { path: '*', element: <Screen heading="Page not found" /> },
    ],
    [entries, counts, user],
  );
  return useRoutes(routes);
}

// What the main area shows while there is no user: no tenant, a failed sign-in, or loading.
function Gate({ forbidden, failed }: { forbidden: boolean; failed: boolean }) {
  if (forbidden)
    return (
      <Screen heading="No access">
        <p className="state-error" role="alert">
          Your account is not assigned to a tenant. Ask an administrator.
        </p>
        <button type="button" onClick={() => logout()}>
          Sign out
        </button>
      </Screen>
    );
  if (failed)
    return (
      <Screen heading="Sign-in failed">
        <p className="state-error" role="alert">
          Sign-in failed.
        </p>
        <button type="button" onClick={() => login()}>
          Retry
        </button>
      </Screen>
    );
  return (
    <Screen heading="erp-lab" title="Loading: erp-lab">
      <p role="status">Loading…</p>
    </Screen>
  );
}

// One always-mounted frame: auth state and the manifest decide only what its nav and main show.
function Layout() {
  const { status, user } = useUser();
  const navigate = useNavigate();
  const [entries, setEntries] = useState<RemoteEntry[] | null>(null);
  const [counts, setCounts] = useState<Record<string, number>>({});
  const [collapsed, setCollapsed] = useState(
    () => localStorage.getItem('erp.nav.collapsed') === '1',
  );
  const { pathname } = useLocation();
  // The gateway marks the end of a login round trip (?login=ok|failed). Read once, then strip it from the address.
  const [marked] = useState(() => new URLSearchParams(location.search).has('login'));
  useEffect(() => {
    const q = new URLSearchParams(location.search);
    if (!q.has('login')) return;
    q.delete('login');
    const rest = q.toString();
    history.replaceState(
      history.state,
      '',
      location.pathname + (rest ? `?${rest}` : '') + location.hash,
    );
  }, []);
  const failed = status === 'signed-out' && marked;
  useEffect(() => {
    if (status === 'signed-out' && failed) sessionStorage.removeItem(RETURN_TO_KEY);
    if (status === 'signed-out' && !failed) login();
  }, [status, failed]);
  // Back can restore the page from the bfcache without running effects.
  useEffect(() => {
    if (status !== 'signed-out') return;
    const onShow = (e: PageTransitionEvent) => e.persisted && login();
    window.addEventListener('pageshow', onShow);
    return () => window.removeEventListener('pageshow', onShow);
  }, [status]);
  useEffect(() => {
    if (!user) return;
    let cancelled = false;
    void loadManifest().then((all) => {
      if (cancelled) return;
      const visible = all.filter((e) => !e.roles || hasRole(user, ...e.roles));
      registerManifestRemotes(visible);
      const returnTo = sessionStorage.getItem(RETURN_TO_KEY);
      sessionStorage.removeItem(RETURN_TO_KEY);
      if (returnTo) void navigate(isSafePath(returnTo) ? returnTo : '/', { replace: true });
      setEntries(visible);
    });
    return () => {
      cancelled = true;
    };
  }, [user, navigate]);
  // Live counts for the home cards, from list endpoints the modules already serve. A failure shows no count.
  useEffect(() => {
    if (!entries) return;
    let cancelled = false;
    for (const e of entries) {
      if (!e.count) continue;
      apiFetch(e.count.url)
        .then((r) => (r.ok ? r.json() : null))
        .then((d: { total?: unknown } | null) => {
          if (!cancelled && typeof d?.total === 'number') {
            setCounts((c) => ({ ...c, [e.name]: d.total as number }));
          }
        })
        .catch(() => undefined);
    }
    return () => {
      cancelled = true;
    };
  }, [entries]);
  const current = entries?.find((e) => pathname === e.route || pathname.startsWith(`${e.route}/`));
  useTenantAccent(user?.tenant?.accent);
  const [theme, setTheme] = useState<Theme>(initialTheme);
  useEffect(() => applyTheme(theme), [theme]);
  const canSearch = entries?.some((e) => e.name === 'customers') ?? false;
  const monthEnd = daysToMonthEnd(new Date());
  return (
    <Frame
      collapsed={collapsed}
      onToggle={() => {
        localStorage.setItem('erp.nav.collapsed', collapsed ? '0' : '1');
        setCollapsed(!collapsed);
      }}
      crumbs={
        <nav aria-label="Breadcrumb" className="crumbs">
          <ol>
            <li>{current ? <Link to="/">Home</Link> : <span>Home</span>}</li>
            {current && (
              <li>
                <Link
                  to={current.route}
                  {...(pathname === current.route && { 'aria-current': 'page' as const })}
                >
                  {current.label}
                </Link>
              </li>
            )}
          </ol>
        </nav>
      }
      tools={
        user && (
          <>
            {canSearch && (
              <form
                role="search"
                className="search"
                onSubmit={(e) => {
                  e.preventDefault();
                  const q = String(new FormData(e.currentTarget).get('q') ?? '').trim();
                  void navigate(q ? `/customers?q=${encodeURIComponent(q)}` : '/customers');
                }}
              >
                <Icon name="search" />
                <label className="visually-hidden" htmlFor="shell-search">
                  Find a customer
                </label>
                <input
                  id="shell-search"
                  name="q"
                  type="search"
                  autoComplete="off"
                  placeholder="Find a customer…"
                />
              </form>
            )}
            <Link to="/" className="icon-btn" aria-label="Needs attention">
              <Icon name="bell" />
            </Link>
            <button
              type="button"
              className="icon-btn"
              aria-label="Toggle dark mode"
              aria-pressed={theme === 'dark'}
              onClick={() => {
                const next = theme === 'dark' ? 'light' : 'dark';
                applyTheme(next, true);
                setTheme(next);
              }}
            >
              <Icon name={theme === 'dark' ? 'moon' : 'sun'} />
            </button>
          </>
        )
      }
      note={
        user && (
          <p className="note">
            <b>
              Month end in {monthEnd} {monthEnd === 1 ? 'day' : 'days'}
            </b>
            The month ends on {monthEndDate(new Date())}.
          </p>
        )
      }
      home={
        <Link to="/" className="brand">
          <span className="brand-mark">
            <BrandGlyph initials={user?.tenant?.initials} />
          </span>
          <span className="nav-label">erp-lab</span>
        </Link>
      }
      user={
        user && (
          <div className="user-menu">
            <span className="avatar" aria-hidden="true">
              {user.name
                .split(/\s+/)
                .slice(0, 2)
                .map((w) => w[0])
                .join('')
                .toUpperCase()}
            </span>
            <span className="who">
              <span className="user-name">{user.name}</span>
              {user.tenant && (
                <span className="role-chip" data-testid="tenant-name">
                  {user.tenant.name}
                </span>
              )}
              {user.roles[0] && (
                <span className="role-chip">{ROLE_LABEL[user.roles[0]] ?? user.roles[0]}</span>
              )}
            </span>
            <button type="button" onClick={() => logout()}>
              <Icon name="sign-out" />
              Sign out
            </button>
          </div>
        )
      }
      links={
        entries?.length
          ? [
              <li key="overview">
                <NavLink to="/" end>
                  <Icon name="home" />
                  <span className="nav-label">Overview</span>
                </NavLink>
              </li>,
              ...entries.map((e) => (
                <li key={e.name}>
                  <NavLink to={e.route} data-count={counts[e.name]}>
                    <Icon name={e.icon} />
                    <span className="nav-label">{e.label}</span>
                  </NavLink>
                </li>
              )),
              ...(user?.roles.includes('admin') ? [<SettingsLink key="settings" />] : []),
            ]
          : undefined
      }
    >
      {entries && user ? (
        <Pages entries={entries} counts={counts} user={user} />
      ) : (
        <Gate forbidden={status === 'forbidden'} failed={failed} />
      )}
    </Frame>
  );
}

function monthEndDate(d: Date) {
  return new Date(d.getFullYear(), d.getMonth() + 1, 0).toLocaleDateString('en-GB', {
    day: 'numeric',
    month: 'long',
  });
}

function daysToMonthEnd(d: Date) {
  return new Date(d.getFullYear(), d.getMonth() + 1, 0).getDate() - d.getDate();
}

export default function App() {
  const [router] = useState(() => createBrowserRouter([{ path: '*', element: <Layout /> }]));
  return (
    <AuthProvider>
      <RouterProvider router={router} />
    </AuthProvider>
  );
}
