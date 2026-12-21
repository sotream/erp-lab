export type RemoteEntry = {
  name: string;
  url: string;
  route: string;
  label: string;
  roles?: string[];
  icon?: string;
  description?: string;
  // a same-origin list URL; the home card shows its `total` next to `label`
  count?: { url: string; label: string };
};

const ROLES = ['admin', 'fleet-manager', 'sales', 'accountant', 'credit-officer'];

const FIELDS = ['name', 'url', 'route', 'label'] as const;

function isCount(c: unknown): c is NonNullable<RemoteEntry['count']> {
  if (typeof c !== 'object' || c === null) return false;
  const { url, label } = c as Record<string, unknown>;
  return (
    typeof url === 'string' &&
    /^\/api\/(?![/\\])/.test(url) &&
    typeof label === 'string' &&
    label !== ''
  );
}

function isValid(e: unknown): e is RemoteEntry {
  if (typeof e !== 'object' || e === null) return false;
  const r = e as Record<string, unknown>;
  return (
    FIELDS.every((f) => typeof r[f] === 'string' && r[f] !== '') &&
    (r.route as string).startsWith('/') &&
    r.route !== '/' &&
    (r.roles === undefined ||
      (Array.isArray(r.roles) &&
        r.roles.every((x) => typeof x === 'string' && ROLES.includes(x)))) &&
    (r.count === undefined || isCount(r.count))
  );
}

function toEntry(e: RemoteEntry): RemoteEntry {
  return {
    name: e.name,
    url: e.url,
    route: e.route,
    label: e.label,
    ...(e.roles && { roles: e.roles }),
    ...(typeof e.icon === 'string' && { icon: e.icon }),
    ...(typeof e.description === 'string' && { description: e.description }),
    ...(e.count && { count: e.count }),
  };
}

export async function loadManifest(url = '/remotes.json'): Promise<RemoteEntry[]> {
  let data: unknown;
  try {
    const res = await fetch(url);
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    data = await res.json();
  } catch (err) {
    console.error(`remotes manifest ${url} unavailable, starting with no modules`, err);
    return [];
  }
  if (!Array.isArray(data)) {
    console.error(`remotes manifest ${url} is not an array, starting with no modules`);
    return [];
  }
  const names = new Set<string>();
  const routes = new Set<string>();
  const out: RemoteEntry[] = [];
  for (const e of data) {
    if (!isValid(e)) {
      console.warn('remotes manifest: dropping invalid entry', e);
    } else if (names.has(e.name) || routes.has(e.route)) {
      console.warn('remotes manifest: dropping duplicate name/route', e);
    } else {
      names.add(e.name);
      routes.add(e.route);
      out.push(toEntry(e));
    }
  }
  return out;
}
