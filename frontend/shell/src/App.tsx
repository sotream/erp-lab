import {
  Component,
  lazy,
  type CSSProperties,
  Suspense,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import {
  createBrowserRouter,
  Link,
  NavLink,
  useLocation,
  useNavigate,
  useRoutes,
} from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { apiFetch, AuthProvider, hasRole, login, logout, RETURN_TO_KEY, useUser } from '@erp/auth';
import { Icon, Logo } from '@erp/icons';
import { CountUp, useScreenTitle } from '@erp/ui';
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

// One accent hue per card, cycled; the label and an arrow carry the meaning, the hue only decorates.
const ROLE_LABEL: Record<string, string> = {
  admin: 'Admin',
  'fleet-manager': 'Fleet manager',
  sales: 'Sales',
  accountant: 'Accountant',
  'credit-officer': 'Credit officer',
};

const HUES = [274, 62, 330, 150, 235];

function ModuleCards({
  entries,
  counts,
}: {
  entries: RemoteEntry[];
  counts: Record<string, number>;
}) {
  return (
    <ul className="module-cards">
      {entries.map((e, n) => (
        <li key={e.name} style={{ '--hue': HUES[n % HUES.length], '--i': n } as CSSProperties}>
          <Link to={e.route}>
            <span className="module-card-icon">
              <Icon name={e.icon} />
            </span>
            <span className="module-card-label">{e.label}</span>
            {e.description && <span className="module-card-text">{e.description}</span>}
            {e.count && counts[e.name] !== undefined && (
              <span className="module-card-count">
                <strong>
                  <CountUp value={counts[e.name] ?? 0} />
                </strong>{' '}
                {e.count.label}
              </span>
            )}
            <span className="module-card-open">
              Open module <Icon name="arrow-right" />
            </span>
          </Link>
        </li>
      ))}
    </ul>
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
  end,
  links,
  collapsed,
  onToggle,
  children,
}: {
  home: ReactNode;
  crumbs?: ReactNode;
  end?: ReactNode;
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
      <header aria-label="erp-lab">
        {home}
        {crumbs}
        {end}
      </header>
      <nav aria-label="Modules" data-collapsed={collapsed || undefined}>
        <ul>{links}</ul>
        <button type="button" className="nav-toggle" aria-expanded={!collapsed} onClick={onToggle}>
          <Icon name={collapsed ? 'chevron-right' : 'chevron-left'} />
          <span className="nav-label">{collapsed ? 'Expand menu' : 'Collapse menu'}</span>
        </button>
      </nav>
      <main id="main" tabIndex={-1}>
        {children}
      </main>
    </>
  );
}

// Same-origin path only: rejects `//x`, `/\x` and absolute URLs.
const isSafePath = (p: string | null): p is string =>
  !!p && /^\/(?![/\\])/.test(p) && !/[\t\r\n]/.test(p);

function Pages({ entries, counts }: { entries: RemoteEntry[]; counts: Record<string, number> }) {
  const routes = useMemo(
    () => [
      {
        path: '/',
        element: entries.length ? (
          <Screen heading="Select a module">
            <ModuleCards entries={entries} counts={counts} />
          </Screen>
        ) : (
          <Screen heading="No modules installed" />
        ),
      },
      ...entries.map((e) => ({ path: `${e.route}/*`, element: remotePage(e) })),
      { path: '*', element: <Screen heading="Page not found" /> },
    ],
    [entries, counts],
  );
  return useRoutes(routes);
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
      home={
        <Link to="/">
          <Logo /> erp-lab
        </Link>
      }
      end={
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
            <span className="user-name">{user.name}</span>
            {user.roles[0] && (
              <span className="role-chip">{ROLE_LABEL[user.roles[0]] ?? user.roles[0]}</span>
            )}
            <button type="button" onClick={() => logout()}>
              <Icon name="sign-out" />
              Sign out
            </button>
          </div>
        )
      }
      links={entries?.map((e) => (
        <li key={e.name}>
          <NavLink to={e.route}>
            <Icon name={e.icon} />
            <span className="nav-label">{e.label}</span>
          </NavLink>
        </li>
      ))}
    >
      {entries ? (
        <Pages entries={entries} counts={counts} />
      ) : failed ? (
        <Screen heading="Sign-in failed">
          <p className="state-error" role="alert">
            Sign-in failed.
          </p>
          <button type="button" onClick={() => login()}>
            Retry
          </button>
        </Screen>
      ) : (
        <Screen heading="erp-lab" title="Loading: erp-lab">
          <p role="status">Loading…</p>
        </Screen>
      )}
    </Frame>
  );
}

export default function App() {
  const [router] = useState(() => createBrowserRouter([{ path: '*', element: <Layout /> }]));
  return (
    <AuthProvider>
      <RouterProvider router={router} />
    </AuthProvider>
  );
}
