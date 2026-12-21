// Parts shared by the return and the swap form: field, damage rows, step focus (ADR 0019).
import { useLayoutEffect, useRef, useState } from 'react';
import { centsText, damageAmountRule, damageDescriptionRule, toCents } from './vehicle-rules';

export type Row = { key: number; description: string; amount: string };
export type Errors = Record<string, string>;
const MAX_ROWS = 10;

export function Field({
  id,
  label,
  value,
  error,
  disabled,
  onChange,
}: {
  id: string;
  label: string;
  value: string;
  error?: string;
  disabled: boolean;
  onChange: (v: string) => void;
}) {
  return (
    <div className="fleet-field">
      <label htmlFor={id}>{label}</label>
      <input
        id={id}
        className="fleet-control"
        autoComplete="off"
        value={value}
        disabled={disabled}
        aria-invalid={error ? true : undefined}
        aria-describedby={error ? `${id}-error` : undefined}
        onChange={(e) => onChange(e.target.value)}
      />
      {error && (
        <p className="fleet-error" id={`${id}-error`}>
          {error}
        </p>
      )}
    </div>
  );
}

/**
 * Every focus request comes with a state change, so the next render's effect finds the new element. While
 * `confirming`, the confirmation text (`stepText`) takes focus instead.
 */
export function useStepFocus(confirming: boolean) {
  const stepText = useRef<HTMLParagraphElement>(null);
  const focusId = useRef<string | null>(null);
  const setFocusId = (id: string | null) => {
    focusId.current = id;
  };
  useLayoutEffect(() => {
    if (focusId.current && !confirming) {
      const el = document.getElementById(focusId.current);
      el?.focus();
      // a disabled element ignores focus: keep the request for the render that enables it
      if (!el || document.activeElement === el) focusId.current = null;
    }
  });
  useLayoutEffect(() => {
    if (confirming) stepText.current?.focus();
  }, [confirming]);
  return { stepText, setFocusId };
}

export const rowId = (key: number, part: 'desc' | 'amount') => `fleet-ret-${part}-${key}`;

export function useDamageRows(setFocusId: (id: string | null) => void) {
  const [rows, setRows] = useState<Row[]>([]);
  const nextKey = useRef(0);
  const setRow = (key: number, patch: Partial<Row>) =>
    setRows((rs) => rs.map((r) => (r.key === key ? { ...r, ...patch } : r)));
  const add = () => {
    const key = nextKey.current++;
    setRows((rs) => [...rs, { key, description: '', amount: '' }]);
    setFocusId(rowId(key, 'desc'));
  };
  const remove = (i: number) => {
    const next = rows[i + 1];
    setRows((rs) => rs.filter((_, j) => j !== i));
    setFocusId(next ? rowId(next.key, 'desc') : 'fleet-ret-add');
  };
  /** Field id of a server field name such as `damages[0].amount`, or null when it is not a damage field. */
  const idOf = (name: string) => {
    const m = /^damages\[(\d+)]\.(description|amount)$/.exec(name);
    const row = m && rows[Number(m[1])];
    return row ? rowId(row.key, m[2] === 'amount' ? 'amount' : 'desc') : null;
  };
  const validate = () => {
    const e: Errors = {};
    for (const r of rows) {
      const d = damageDescriptionRule(r.description);
      const a = damageAmountRule(r.amount);
      if (d) e[rowId(r.key, 'desc')] = d;
      if (a) e[rowId(r.key, 'amount')] = a;
    }
    return e;
  };
  const payload = () =>
    rows.map((r) => ({ description: r.description.trim(), amount: r.amount.trim() }));
  return { rows, setRow, add, remove, idOf, validate, payload };
}

export function DamageRows({
  d,
  errors,
  off,
}: {
  d: ReturnType<typeof useDamageRows>;
  errors: Errors;
  off: boolean;
}) {
  const { rows } = d;
  const cents = rows.map((r) => toCents(r.amount) ?? 0).reduce((a, b) => a + b, 0);
  return (
    <>
      {rows.map((r, i) => (
        <div key={r.key} className="fleet-damage">
          <Field
            id={rowId(r.key, 'desc')}
            label={`Damage ${i + 1} description`}
            value={r.description}
            error={errors[rowId(r.key, 'desc')]}
            disabled={off}
            onChange={(description) => d.setRow(r.key, { description })}
          />
          <Field
            id={rowId(r.key, 'amount')}
            label={`Damage ${i + 1} amount (EUR)`}
            value={r.amount}
            error={errors[rowId(r.key, 'amount')]}
            disabled={off}
            onChange={(amount) => d.setRow(r.key, { amount })}
          />
          <button className="fleet-button" type="button" disabled={off} onClick={() => d.remove(i)}>
            Remove damage {i + 1}
          </button>
        </div>
      ))}
      <div className="fleet-actions">
        <button
          id="fleet-ret-add"
          className="fleet-button"
          type="button"
          disabled={off || rows.length >= MAX_ROWS}
          onClick={d.add}
        >
          Add damage
        </button>
        {rows.length >= MAX_ROWS && <span>Up to 10 damages</span>}
      </div>
      <p>Damages total: {centsText(cents)} EUR</p>
    </>
  );
}
