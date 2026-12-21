import type { Tone } from '@erp/ui';
import type { Contract } from './api';

export const STATUS_LABEL: Record<Contract['status'], string> = {
  DRAFT: 'Draft',
  SIGNING: 'Signing',
  SIGNED: 'Signed',
  BUYING_OUT: 'Buying out',
  RETURNING: 'Returning',
  CLOSED: 'Closed',
  CANCELLED: 'Cancelled',
};

export const TONE: Record<Contract['status'], Tone> = {
  DRAFT: 'neutral',
  SIGNING: 'warning',
  SIGNED: 'success',
  BUYING_OUT: 'accent',
  RETURNING: 'info',
  CLOSED: 'neutral',
  CANCELLED: 'danger',
};

export const formatDateTime = (iso: string) => iso.slice(0, 16).replace('T', ' ');

/** "0.0590" to "5.90 %". */
export const formatRate = (rate: string) => `${(Number(rate) * 100).toFixed(2)} %`;

/** An instant as YYYY-MM-DD in the backend's zone. */
export const berlinDate = (iso: string) =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin' }).format(new Date(iso));

/** Today as YYYY-MM-DD in the backend's zone, so "before start" agrees with the server. */
export const todayBerlin = () => berlinDate(new Date().toISOString());

const km = new Intl.NumberFormat('en-IE', { maximumFractionDigits: 0 });
export const formatKm = (n: number) => km.format(n);
