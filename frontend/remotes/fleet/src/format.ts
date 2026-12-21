import type { Tone } from '@erp/ui';
import type { Status } from './api';

const eur = new Intl.NumberFormat('en-IE', { style: 'currency', currency: 'EUR' });
const km = new Intl.NumberFormat('en-IE', { maximumFractionDigits: 0 });

// ponytail: Number() is exact enough for display of a 2-decimal price up to 10,000,000.
export const formatPrice = (price: string) => eur.format(Number(price));
export const formatKm = (n: number) => `${km.format(n)} km`;

export const STATUS_LABEL: Record<Status, string> = {
  IN_STOCK: 'In stock',
  LEASED: 'Leased',
  IN_SERVICE: 'In service',
  SOLD: 'Sold',
};

export const TONE: Record<Status, Tone> = {
  IN_STOCK: 'success',
  LEASED: 'info',
  IN_SERVICE: 'warning',
  SOLD: 'neutral',
};

/** Today as YYYY-MM-DD in the backend's zone, so "before the lease start" agrees with the server. */
export const todayBerlin = () =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin' }).format(new Date());
