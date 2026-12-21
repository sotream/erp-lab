import { apiFetch } from '@erp/auth';

export type Status = 'SCHEDULED' | 'ISSUED' | 'OVERDUE' | 'PAID' | 'VOID';

export type Final = {
  returnDate: string;
  monthsOfUse: number;
  kmPerYear: number;
  kmAllowance: number;
  kmDriven: number;
  kmExcess: number;
  kmExcessBilled?: number;
  ratePerKm: string;
  excessCharge: string;
  damages: { description: string; amount: string }[];
  damagesTotal: string;
  lateReturn?: { contractEnd: string; daysLate: number; monthlyPayment: string; charge: string };
  earlyTermination?: {
    installmentsVoided: number;
    remainingPrincipal: string;
    penaltyRate: string;
    penalty: string;
  };
};

export type SwapLines = {
  swapId: string;
  swapDate: string;
  monthsOfUse: number;
  kmPerYear: number;
  kmAllowance: number;
  kmDriven: number;
  kmExcessBilled: number;
  kmExcess: number;
  ratePerKm: string;
  excessCharge: string;
  damages: { description: string; amount: string }[];
  damagesTotal: string;
};

export type Buyout = {
  buyoutDate: string;
  residualValue: string;
  installmentsVoided?: number;
  remainingPrincipal?: string;
  contractEnd?: string;
  daysLate?: number;
  monthlyPayment?: string;
  lateUseCharge?: string;
};

export type Invoice = {
  id: string;
  contractId: string;
  customerId: string;
  customerName: string;
  installment: number;
  installments: number;
  issueDate: string;
  dueDate: string;
  amount: string;
  lateFees: string;
  paid: string;
  outstanding: string;
  status: Status;
  issuedOn: string | null;
  version: number;
  kind?: 'INSTALLMENT' | 'FINAL' | 'SWAP' | 'BUYOUT';
  final?: Final;
  buyout?: Buyout;
  swap?: SwapLines;
  // the reason only reaches accountant and admin
  waiver?: { amount: string; reason?: string; waivedBy: string; waivedAt: string };
  // the list answers summaries without the lines
  payments?: {
    amount: string;
    paidOn: string;
    recordedBy: string;
    recordedAt: string;
    source?: 'PAYMENT' | 'CREDIT';
  }[];
  credited?: string;
  creditable?: string;
  // the reason only reaches accountant and admin
  creditNotes?: { amount: string; reason?: string; issuedBy: string; issuedAt: string }[];
  creditBalance?: string; // the contract's
  fees?: { feeDate: string; kind: 'ONE_OFF' | 'DAILY'; amount: string }[];
};

export type Page<T> = { items: T[]; page: number; size: number; total: number };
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

export function listInvoices(status: string, page: number) {
  const p = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
  if (status) p.set('status', status);
  return request<Page<Invoice>>(`/api/billing/invoices?${p}`);
}

export const getInvoice = (id: string) =>
  request<Invoice>(`/api/billing/invoices/${encodeURIComponent(id)}`);

export const recordPayment = (
  id: string,
  body: { amount: string; paidOn: string; version: number },
) =>
  request<Invoice>(`/api/billing/invoices/${encodeURIComponent(id)}/payments`, {
    method: 'POST',
    body: JSON.stringify(body),
  });

export const waiveFees = (id: string, body: { reason: string; version: number }) =>
  request<Invoice>(`/api/billing/invoices/${encodeURIComponent(id)}/fee-waiver`, {
    method: 'POST',
    body: JSON.stringify(body),
  });

export const issueCreditNote = (
  id: string,
  body: { amount: string; reason: string; version: number },
) =>
  request<Invoice>(`/api/billing/invoices/${encodeURIComponent(id)}/credit-notes`, {
    method: 'POST',
    body: JSON.stringify(body),
  });
