import { apiFetch } from '@erp/auth';

export const STATUSES = ['IN_STOCK', 'LEASED', 'IN_SERVICE', 'SOLD'] as const;
export type Status = (typeof STATUSES)[number];

export type Vehicle = {
  id: string;
  vin: string;
  make: string;
  model: string;
  year: number;
  listPrice: string;
  mileageKm: number;
  status: Status;
  version: number;
  contractId?: string | null;
  leaseStartDate?: string | null;
  returnId?: string | null;
  leaseListPrice?: string | null;
  soldOn?: string | null;
};

export type Damage = { description: string; amount: string };
export type VehicleReturn = {
  id: string;
  returnDate: string;
  odometerKm: number;
  kmDriven: number;
  damages: Damage[];
  damagesTotal: string;
};

export type VehiclePage = { items: Vehicle[]; page: number; size: number; total: number };
export type NewVehicle = Omit<Vehicle, 'id' | 'status' | 'version'>;
export type FieldError = { field: string; message: string };

export const PAGE_SIZE = 20;
export const FORBIDDEN = 'You are not allowed to do that.';

/** status 0 means the request never got a response. */
export class ApiError extends Error {
  status: number;
  errors: FieldError[];
  constructor(status: number, message: string, errors: FieldError[] = []) {
    super(message);
    this.status = status;
    this.errors = errors;
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let res: Response;
  try {
    res = await apiFetch(`/api/fleet${path}`, {
      ...init,
      headers: init?.body ? { 'content-type': 'application/json' } : undefined,
    });
  } catch {
    throw new ApiError(0, 'Network error');
  }
  if (res.ok) return (await res.json()) as T;
  let body: { title?: string; detail?: string; errors?: FieldError[] } = {};
  try {
    body = await res.json();
  } catch {
    // not JSON: keep the status only
  }
  throw new ApiError(
    res.status,
    body.detail ?? body.title ?? `HTTP ${res.status}`,
    Array.isArray(body.errors) ? body.errors : [],
  );
}

const post = <T>(path: string, body: unknown) =>
  request<T>(path, { method: 'POST', body: JSON.stringify(body) });

export function listVehicles(status: Status | null, page: number) {
  const q = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
  if (status) q.set('status', status);
  return request<VehiclePage>(`/vehicles?${q}`);
}

export const getVehicle = (id: string) => request<Vehicle>(`/vehicles/${encodeURIComponent(id)}`);
export const registerVehicle = (v: NewVehicle) => post<Vehicle>('/vehicles', v);
export const changeStatus = (id: string, status: Status, version: number) =>
  post<Vehicle>(`/vehicles/${encodeURIComponent(id)}/status`, { status, version });
export const recordMileage = (id: string, mileageKm: number, version: number) =>
  post<Vehicle>(`/vehicles/${encodeURIComponent(id)}/mileage`, { mileageKm, version });
export const recordReturn = (id: string, version: number, odometerKm: number, damages: Damage[]) =>
  post<VehicleReturn>(`/vehicles/${encodeURIComponent(id)}/return`, {
    version,
    odometerKm,
    damages,
  });
export const getReturn = (id: string) =>
  request<VehicleReturn>(`/returns/${encodeURIComponent(id)}`);

export type VehicleSwap = {
  id: string;
  contractId: string;
  oldVehicleId: string;
  newVehicleId: string;
  swapDate: string;
  odometerKm: number;
  kmDriven: number;
  damages: Damage[];
  damagesTotal: string;
  oldVehicleStatus: Status;
};
export const swapVehicle = (
  id: string,
  version: number,
  replacementVehicleId: string,
  odometerKm: number,
  damages: Damage[],
) =>
  post<VehicleSwap>(`/vehicles/${encodeURIComponent(id)}/swap`, {
    version,
    replacementVehicleId,
    odometerKm,
    damages,
  });

/** One page (100) of the in-stock vehicles priced within [min, max], both inclusive plain decimals. */
export function listInStock(minListPrice: string, maxListPrice: string, page: number) {
  const q = new URLSearchParams({ status: 'IN_STOCK', minListPrice, maxListPrice });
  q.set('page', String(page));
  q.set('size', '100');
  return request<VehiclePage>(`/vehicles?${q}`);
}
