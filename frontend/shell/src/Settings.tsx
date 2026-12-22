import { useEffect, useId, useState, type FormEvent } from 'react';
import { apiFetch, useUser, type Tenant } from '@erp/auth';
import { Select, useScreenTitle } from '@erp/ui';

/** The tenant accents of tokens.css (`:root[data-accent=...]`); the gateway accepts the same slugs (ADR 0027). */
export const ACCENTS = [
  { value: 'terracotta', label: 'Terracotta' },
  { value: 'ocean', label: 'Ocean' },
  { value: 'forest', label: 'Forest' },
  { value: 'plum', label: 'Plum' },
  { value: 'slate', label: 'Slate' },
];

/** Tenant branding (ADR 0027): set the accent slug that tokens.css styles; no inline style. Terracotta is the default. */
export function useTenantAccent(accent: string | undefined): void {
  useEffect(() => {
    const root = document.documentElement;
    if (accent && accent !== 'terracotta' && ACCENTS.some((a) => a.value === accent)) {
      root.dataset.accent = accent;
    } else delete root.dataset.accent;
  }, [accent]);
}

export function Settings({ tenant }: { tenant: Tenant }) {
  const { titleRef } = useScreenTitle('Tenant settings');
  const { reload } = useUser();
  const uid = useId();
  const [name, setName] = useState(tenant.name);
  const [accent, setAccent] = useState(tenant.accent ?? 'terracotta');
  const [initials, setInitials] = useState(tenant.initials ?? '');
  const [errors, setErrors] = useState<{ name?: string; initials?: string }>({});
  const [message, setMessage] = useState<{ kind: 'status' | 'alert'; text: string } | null>(null);
  const [busy, setBusy] = useState(false);

  async function save(e: FormEvent) {
    e.preventDefault();
    if (busy) return; // not `disabled`: a button that flips disabled mid-request is measured at the wrong moment
    const next = {
      name: name.trim() ? undefined : 'Enter a name',
      initials: /^[A-Za-z0-9]{1,3}$/.test(initials) ? undefined : 'Use 1 to 3 letters or digits',
    };
    setErrors(next);
    setMessage(null);
    if (next.name || next.initials) return;
    setBusy(true);
    try {
      const res = await apiFetch(`/api/tenants/${encodeURIComponent(tenant.id)}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ name: name.trim(), accent, initials }),
      });
      if (res.ok) {
        setMessage({ kind: 'status', text: 'Settings saved' });
        reload?.();
      } else
        setMessage({
          kind: 'alert',
          text: 'The settings were not saved. Check the values and try again.',
        });
    } catch {
      setMessage({ kind: 'alert', text: 'The settings were not saved. Try again.' });
    } finally {
      setBusy(false);
    }
  }

  const field = (id: string, err?: string) => ({
    id,
    ...(err && { 'aria-invalid': true, 'aria-describedby': `${id}-error` }),
  });
  return (
    <>
      <h1 ref={titleRef}>Tenant settings</h1>
      <form className="settings-form" onSubmit={(e) => void save(e)} noValidate>
        <div className="settings-field">
          <label htmlFor={`${uid}-name`}>Name</label>
          <input
            className="settings-control"
            autoComplete="off"
            value={name}
            onChange={(e) => setName(e.target.value)}
            {...field(`${uid}-name`, errors.name)}
          />
          {errors.name && (
            <p className="settings-error" id={`${uid}-name-error`}>
              {errors.name}
            </p>
          )}
        </div>
        <div className="settings-field">
          <label htmlFor={`${uid}-accent`}>Accent</label>
          <Select id={`${uid}-accent`} options={ACCENTS} value={accent} onValueChange={setAccent} />
        </div>
        <div className="settings-field">
          <label htmlFor={`${uid}-initials`}>Logo initials</label>
          <input
            className="settings-control"
            autoComplete="off"
            maxLength={8}
            value={initials}
            onChange={(e) => setInitials(e.target.value)}
            {...field(`${uid}-initials`, errors.initials)}
          />
          {errors.initials && (
            <p className="settings-error" id={`${uid}-initials-error`}>
              {errors.initials}
            </p>
          )}
        </div>
        <div className="settings-actions">
          <button type="submit" className="settings-button" aria-busy={busy}>
            Save
          </button>
        </div>
        {message?.kind === 'status' && <p role="status">{message.text}</p>}
        {message?.kind === 'alert' && (
          <p className="state-error" role="alert">
            {message.text}
          </p>
        )}
      </form>
    </>
  );
}
