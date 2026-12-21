import { apiFetch } from '@erp/auth';

export type Row = {
  number: number;
  dueDate: string;
  payment: string;
  interest: string;
  principal: string;
  balance: string;
};

export type Quote = {
  residualValue: string;
  monthlyPayment: string;
  totalPayments: string;
  totalInterest: string;
  annualRate: string;
  schedule: Row[];
};

export type Swap = {
  swapId: string;
  swapDate: string;
  oldVehicle: { id: string; vin: string };
  newVehicle: { id: string; vin: string };
  odometerKm: number;
  newStartKm: number;
};

export type Contract = {
  id: string;
  customerName: string;
  vehicle: { id: string; vin: string; make: string; model: string; listPrice: string };
  termMonths: number;
  downPayment: string;
  residualPercent: string;
  residualValue: string;
  kmPerYear: number;
  annualRate: string;
  monthlyPayment: string;
  totalPayments: string;
  totalInterest: string;
  startDate: string;
  status: 'DRAFT' | 'SIGNING' | 'SIGNED' | 'BUYING_OUT' | 'RETURNING' | 'CLOSED' | 'CANCELLED';
  cancellation: { reason: string; cancelledBy: string; cancelledAt: string } | null;
  version: number;
  returnedAt?: string;
  buyoutFrom?: string;
  buyout?: { date: string; requestedBy: string; requestedAt: string };
  closedAt?: string;
  finalInvoiceId?: string;
  schedule?: Row[];
  swaps?: Swap[];
};

export type Page<T> = { items: T[]; page: number; size: number; total: number };
export type FieldError = { field: string; message: string };
export type QuoteRequest = {
  listPrice: string;
  downPayment: string;
  termMonths: number;
  residualPercent: string;
  kmPerYear: number;
  startDate?: string;
};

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

export const quote = (q: QuoteRequest) =>
  request<Quote>('/api/quotes', { method: 'POST', body: JSON.stringify(q) });

export function listContracts(status: string, page: number) {
  const p = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
  if (status) p.set('status', status);
  return request<Page<Contract>>(`/api/contracts?${p}`);
}

export const getContract = (id: string) =>
  request<Contract>(`/api/contracts/${encodeURIComponent(id)}`);

export const cancelContract = (id: string, body: { reason: string; version: number }) =>
  request<Contract>(`/api/contracts/${encodeURIComponent(id)}/cancel`, {
    method: 'POST',
    body: JSON.stringify(body),
  });

export const signContract = (id: string, body: { version: number }) =>
  request<Contract>(`/api/contracts/${encodeURIComponent(id)}/sign`, {
    method: 'POST',
    body: JSON.stringify(body),
  });

export type Application = {
  id: string;
  customerId: string;
  vehicle: Contract['vehicle'];
  termMonths: number;
  downPayment: string;
};

export type Customer = {
  kind: 'PERSON' | 'COMPANY';
  firstName?: string;
  lastName?: string;
  companyName?: string;
};

export const getApplication = (id: string) =>
  request<Application>(`/api/applications/${encodeURIComponent(id)}`);

export const getCustomer = (id: string) =>
  request<Customer>(`/api/customers/${encodeURIComponent(id)}`);

export const prepareContract = (body: {
  applicationId: string;
  residualPercent: string;
  kmPerYear: number;
  startDate?: string;
}) => request<Contract>('/api/contracts', { method: 'POST', body: JSON.stringify(body) });

export const buyoutContract = (id: string, body: { version: number }) =>
  request<Contract>(`/api/contracts/${encodeURIComponent(id)}/buyout`, {
    method: 'POST',
    body: JSON.stringify(body),
  });
