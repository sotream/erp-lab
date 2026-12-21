import type { VehiclePage } from './api';

// ponytail: unbounded in-memory cache per session, a few pages at most; add a size cap if pages multiply.
export const listCache = new Map<string, VehiclePage>();
export const clearListCache = () => listCache.clear();
