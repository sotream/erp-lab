import { loadRemote, registerRemotes } from '@module-federation/enhanced/runtime';
import type { ComponentType } from 'react';
import type { RemoteEntry } from './manifest';

export function registerManifestRemotes(entries: RemoteEntry[]): void {
  if (entries.length) registerRemotes(entries.map(({ name, url }) => ({ name, entry: url })));
}

// Convention: every remote exposes its root component as `./App` (default export).
// loadRemote can reject or resolve to null; both are turned into a thrown error.
export async function loadRemoteComponent(entry: RemoteEntry): Promise<ComponentType> {
  const mod = await loadRemote<{ default: ComponentType }>(`${entry.name}/App`);
  if (!mod?.default) throw new Error(`Remote ${entry.name} has no ./App module`);
  return mod.default;
}
