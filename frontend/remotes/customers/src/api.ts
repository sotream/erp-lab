import { apiFetch } from '@erp/auth';

export type Customer = {
  id: string;
  kind: 'PERSON' | 'COMPANY';
  firstName?: string;
  lastName?: string;
  dateOfBirth?: string;
  companyName?: string;
  registrationNumber?: string;
  email: string;
  registeredAt: string;
  version: number;
};

export type Application = {
  id: string;
  customerId: string;
  vehicle: { id: string; vin: string; make: string; model: string; listPrice: string };
  status: 'APPROVED' | 'IN_REVIEW' | 'REJECTED';
  score: number;
  submittedAt: string;
  version: number;
};

export type Page<T> = { items: T[]; page: number; size: number; total: number };
export type NewCustomer = Omit<Customer, 'id' | 'registeredAt' | 'version'>;
export type FieldError = { field: string; message: string };

export const PAGE_SIZE = 20;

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
    res = await apiFetch(path, {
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

export function listCustomers(q: string, page: number) {
  const p = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
  if (q) p.set('q', q);
  return request<Page<Customer>>(`/api/customers?${p}`);
}

export const getCustomer = (id: string) =>
  request<Customer>(`/api/customers/${encodeURIComponent(id)}`);

export const registerCustomer = (c: NewCustomer) =>
  request<Customer>('/api/customers', { method: 'POST', body: JSON.stringify(c) });

export const listApplications = (customerId: string) =>
  request<Page<Application>>(
    `/api/applications?${new URLSearchParams({ customerId, size: '100' })}`,
  );

export type FullApplication = Application & {
  termMonths: number;
  downPayment: string;
  monthlyIncome: string;
  monthlyObligations: string;
  paymentEstimate: string;
  burden: string;
  reasons: string[];
  decision: { reason: string; decidedBy: string; decidedAt: string } | null;
};

export type Vehicle = Application['vehicle'];
export type NewApplication = {
  customerId: string;
  vehicleId: string;
  termMonths: number;
  downPayment: string;
  monthlyIncome: string;
  monthlyObligations: string;
};

// ponytail: the queue shows the first 100 applications; add a pager when a status holds more.
export const listAllApplications = (status: string) => {
  const p = new URLSearchParams({ size: '100' });
  if (status) p.set('status', status);
  return request<Page<Application>>(`/api/applications?${p}`);
};

export const getApplication = (id: string) =>
  request<FullApplication>(`/api/applications/${encodeURIComponent(id)}`);

export const submitApplication = (a: NewApplication) =>
  request<FullApplication>('/api/applications', { method: 'POST', body: JSON.stringify(a) });

export const decideApplication = (
  id: string,
  body: { decision: 'APPROVED' | 'REJECTED'; reason: string; version: number },
) =>
  request<FullApplication>(`/api/applications/${encodeURIComponent(id)}/decision`, {
    method: 'POST',
    body: JSON.stringify(body),
  });

// ponytail: the picker lists the first 100 in-stock cars; add VIN search when the fleet grows past that.
export const listInStock = () =>
  request<Page<Vehicle>>('/api/fleet/vehicles?status=IN_STOCK&size=100');
