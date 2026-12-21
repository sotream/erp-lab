# ADR 0004: Same-origin API proxy

Status: Accepted, 2026-11-26

## Context

Remotes call the backend under `/api`. The shell and each remote are served from different origins, and the gateway from a third one. If a remote calls the gateway directly, every call is cross-origin.

## Decision

The shell proxies `/api` to the gateway. A remote calls `/api/...` on the origin it was loaded into and never learns the gateway address.

- Dev: the Rspack dev server of the shell (and of each remote, so it also works standalone) proxies `/api` to `${ERP_GATEWAY_URL:-http://localhost:8080}`.
- Container: `nginx-spa.conf` is an nginx template shared by every frontend app. It sets `resolver 127.0.0.11; set $gw "${ERP_GATEWAY_URL}";` and `location /api/ { proxy_pass $gw; }`. `/api` never falls back to `index.html`.

Alternative rejected: remotes call the gateway directly and the gateway answers with CORS. That adds a preflight to calls with a JSON body, needs every remote to know the gateway address, and splits the origin the coming auth cookie or token belongs to.

## Consequences

- No preflight per call, and one origin for auth later.
- Gateway CORS stays for direct calls (tools, `curl`, a client on another origin).
- The upstream is a variable, so nginx resolves the host per request and starts before the gateway exists.
- `ERP_GATEWAY_URL` must be `scheme://host:port` with no path, so `proxy_pass $gw` forwards the original URI.
- A remote container gets the same `/api` proxy. The image defaults `ERP_GATEWAY_URL` to `http://gateway:8080`.
- Static assets carry `Access-Control-Allow-Origin: *`, because the shell still loads a remote's manifest and chunks from another origin.
