import type { Tone } from '@erp/ui';
import type { Application, Customer } from './api';

export const displayName = (c: Customer) =>
  c.kind === 'PERSON' ? `${c.firstName} ${c.lastName}` : (c.companyName ?? '');

export const STATUS_LABEL: Record<Application['status'], string> = {
  IN_REVIEW: 'In review',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
};

export const TONE: Record<Application['status'], Tone> = {
  IN_REVIEW: 'warning',
  APPROVED: 'success',
  REJECTED: 'danger',
};

export const formatDate = (iso: string) => iso.slice(0, 10);

export const formatDateTime = (iso: string) => iso.slice(0, 16).replace('T', ' ');

/** "1234.5" to 123450; null unless the text is a plain amount with at most two decimals. */
function toCents(text: string): bigint | null {
  const m = /^(\d+)(?:\.(\d{1,2}))?$/.exec(text.trim());
  return m ? BigInt(m[1]! + (m[2] ?? '').padEnd(2, '0')) : null;
}

/**
 * Monthly payment as "400.00", mirroring the service's (price - down) / term at scale 2 HALF_UP.
 * Integer cents only; null when an input is missing or invalid or the term is outside 12 to 60.
 */
export function estimate(price: string, down: string, term: string): string | null {
  const p = toCents(price);
  const d = toCents(down);
  if (p === null || d === null || d > p || !/^\d+$/.test(term.trim())) return null;
  const n = BigInt(term.trim());
  if (n < 12n || n > 60n) return null;
  const cents = (2n * (p - d) + n) / (2n * n);
  const s = cents.toString().padStart(3, '0');
  return `${s.slice(0, -2)}.${s.slice(-2)}`;
}

/** Document-title prefix of a screen that loads: `Loading: ` until settled, `Error: ` when it failed. */
export const loadPrefix = (settled: boolean, failed: boolean) =>
  settled ? (failed ? 'Error: ' : '') : 'Loading: ';
