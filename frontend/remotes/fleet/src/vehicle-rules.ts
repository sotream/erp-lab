// One source for the vehicle rules; mirrors the API's validation. Each rule returns a message or null.
export const normaliseVin = (v: string) => v.trim().toUpperCase();

export const vinRule = (v: string) =>
  /^[A-HJ-NPR-Z0-9]{17}$/.test(normaliseVin(v))
    ? null
    : 'VIN is 17 letters and digits, without I, O or Q';

const textRule = (label: string) => (v: string) => {
  if (v.trim() === '') return `${label} is required`;
  return v.trim().length > 60 ? `${label} is at most 60 characters` : null;
};
export const makeRule = textRule('Make');
export const modelRule = textRule('Model');

export const yearRule = (v: string) => {
  const max = new Date().getFullYear() + 1;
  const n = Number(v);
  return v.trim() !== '' && Number.isInteger(n) && n >= 1990 && n <= max
    ? null
    : `Year is a whole number from 1990 to ${max}`;
};

export const priceRule = (v: string) => {
  const t = v.trim();
  if (!/^\d+(\.\d{1,2})?$/.test(t)) return 'List price is an amount with up to 2 decimals';
  const n = Number(t);
  return n > 0 && n <= 10_000_000 ? null : 'List price is above 0 and at most 10,000,000.00';
};

export const mileageRule = (v: string, min = 0) => {
  const t = v.trim();
  if (!/^\d+$/.test(t)) return 'Mileage is a whole number of km';
  const n = Number(t);
  if (n > 2_000_000) return 'Mileage is at most 2,000,000 km';
  return n < min ? `Mileage cannot be below the current ${min} km` : null;
};

export const odometerRule = (v: string, min: number) => {
  const t = v.trim();
  if (!/^\d+$/.test(t)) return 'Odometer is a whole number of km';
  const n = Number(t);
  if (n > 2_000_000) return 'Odometer is at most 2,000,000 km';
  return n < min ? `Odometer cannot be below the current ${min} km` : null;
};

export const damageDescriptionRule = (v: string) => {
  if (v.trim() === '') return 'Description is required';
  return v.trim().length > 200 ? 'Description is at most 200 characters' : null;
};

/** "350.5" to 35050; null when it is not a plain amount with up to 2 decimals. Integer maths, no floats. */
export const toCents = (v: string) => {
  const m = /^(\d{1,5})(?:\.(\d{1,2}))?$/.exec(v.trim());
  return m ? Number(m[1]) * 100 + Number((m[2] ?? '').padEnd(2, '0')) : null;
};

export const damageAmountRule = (v: string) => {
  const c = toCents(v);
  return c !== null && c > 0 && c <= 2_000_000
    ? null
    : 'Amount is above 0 and at most 20000.00, with up to 2 decimals';
};

export const centsText = (c: number) =>
  `${Math.trunc(c / 100)}.${String(c % 100).padStart(2, '0')}`;

const bigText = (c: bigint) => `${c / 100n}.${String(c % 100n).padStart(2, '0')}`;

/**
 * The replacement price band of a list price (design D3): lower = 90 % rounded up, upper = 110 % rounded down to
 * a cent, in exact integer cents (BigInt, no floats). Null when the price is not a plain amount.
 */
export function priceBand(listPrice: string) {
  const m = /^(\d+)(?:\.(\d{1,2}))?$/.exec(listPrice.trim());
  if (!m) return null;
  const cents = BigInt(m[1]!) * 100n + BigInt((m[2] ?? '').padEnd(2, '0') || '0');
  return { lower: bigText((cents * 9n + 9n) / 10n), upper: bigText((cents * 11n) / 10n) };
}
