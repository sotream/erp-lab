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
import { createBrowserRouter, Link, NavLink, useNavigate, useRoutes } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { AuthProvider, hasRole, login, logout, RETURN_TO_KEY, useUser } from '@erp/auth';
import { Icon, Logo } from '@erp/icons';
import { useScreenTitle } from '@erp/ui';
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
const HUES = [274, 62, 330, 150, 235];

function ModuleCards({ entries }: { entries: RemoteEntry[] }) {
  return (
    <ul className="module-cards">
      {entries.map((e, n) => (
        <li key={e.name} style={{ '--hue': HUES[n % HUES.length] } as CSSProperties}>
          <Link to={e.route}>
            <span className="module-card-icon">
              <Icon name={e.icon} />
            </span>
            <span className="module-card-label">{e.label}</span>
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
  end,
  links,
  children,
}: {
  home: ReactNode;
  end?: ReactNode;
  links?: ReactNode;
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
        {end}
      </header>
      <nav aria-label="Modules">
        <ul>{links}</ul>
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

function Pages({ entries }: { entries: RemoteEntry[] }) {
  const routes = useMemo(
    () => [
      {
        path: '/',
        element: entries.length ? (
          <Screen heading="Select a module">
            <ModuleCards entries={entries} />
          </Screen>
        ) : (
          <Screen heading="No modules installed" />
        ),
      },
      ...entries.map((e) => ({ path: `${e.route}/*`, element: remotePage(e) })),
      { path: '*', element: <Screen heading="Page not found" /> },
    ],
    [entries],
  );
  return useRoutes(routes);
}

// One always-mounted frame: auth state and the manifest decide only what its nav and main show.
function Layout() {
  const { status, user } = useUser();
  const navigate = useNavigate();
  const [entries, setEntries] = useState<RemoteEntry[] | null>(null);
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
  return (
    <Frame
      home={
        <Link to="/">
          <Logo /> erp-lab
        </Link>
      }
      end={
        user && (
          <div className="user-menu">
            <span>{user.name}</span>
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
            {e.label}
          </NavLink>
        </li>
      ))}
    >
      {entries ? (
        <Pages entries={entries} />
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
