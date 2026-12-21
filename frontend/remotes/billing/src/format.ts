import type { Tone } from '@erp/ui';
import type { Invoice } from './api';

export const STATUS_LABEL: Record<Invoice['status'], string> = {
  SCHEDULED: 'Scheduled',
  ISSUED: 'Issued',
  OVERDUE: 'Overdue',
  PAID: 'Paid',
  VOID: 'Void',
};

export const TONE: Record<Invoice['status'], Tone> = {
  SCHEDULED: 'neutral',
  ISSUED: 'info',
  OVERDUE: 'danger',
  PAID: 'success',
  VOID: 'neutral',
};

const km = new Intl.NumberFormat('en-IE', { maximumFractionDigits: 0 });
export const formatKm = (n: number) => km.format(n);

export const KIND_LABEL = { ONE_OFF: 'One-off', DAILY: 'Daily' };

/** Today as YYYY-MM-DD in the backend's zone, so "not in the future" agrees with the server. */
export const todayBerlin = () =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin' }).format(new Date());

/** "123.45" to 12345n: money compares as integer cents, never as floats. */
export const cents = (money: string) => {
  const [whole = '0', frac = ''] = money.split('.');
  return BigInt(whole + frac.padEnd(2, '0').slice(0, 2));
};

/** An instant as YYYY-MM-DD in the backend's zone. */
export const dateBerlin = (instant: string) =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin' }).format(new Date(instant));
