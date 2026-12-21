export interface SecurityHeaderOptions {
  /** Origins of the remotes (`http://host:port`), empty on a remote. */
  remoteOrigins?: string[];
  /** `ws://` origins added to `connect-src` for HMR (dev only). */
  wsOrigins?: string[];
}
export function securityHeaders(options?: SecurityHeaderOptions): Record<string, string>;
