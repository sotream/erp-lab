import { fireEvent, render, screen } from '@testing-library/react';
import { StrictMode, type ReactNode, type RefObject } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { Dialog } from '../src/index.ts';

type Props = Partial<Parameters<typeof Dialog>[0]>;

function refTo(el: HTMLElement | null): RefObject<HTMLElement | null> {
  return { current: el };
}

function setup(props: Props = {}, children: ReactNode = <input aria-label="Amount" />) {
  const onClose = vi.fn();
  const focusFallback = vi.fn();
  const all = {
    title: 'Record mileage',
    onClose,
    returnFocusTo: refTo(null),
    focusFallback,
    actions: <button type="button">Cancel</button>,
    ...props,
  } as Parameters<typeof Dialog>[0];
  const ui = (p = all) => <Dialog {...p}>{children}</Dialog>;
  const view = render(ui());
  return { ...view, ui, all, onClose: all.onClose, focusFallback: all.focusFallback };
}

const dialogEl = () => screen.getByRole('dialog') as HTMLDialogElement;
const cancelEvent = () => new Event('cancel', { cancelable: true });

afterEach(() => vi.restoreAllMocks());

describe('Named by its title', () => {
  it('is a dialog named by its h2 title', () => {
    setup();
    expect(screen.getByRole('dialog', { name: 'Record mileage' })).toBeTruthy();
    expect(screen.getByRole('heading', { level: 2, name: 'Record mileage' })).toBeTruthy();
  });

  it('has a button named Close', () => {
    setup();
    expect(screen.getByRole('button', { name: 'Close' })).toBeTruthy();
  });

  it('renders the alert and then the actions in the action row', () => {
    setup({
      alert: 'Not allowed',
      actions: (
        <>
          <button type="button">Cancel</button>
          <button type="button">Save</button>
        </>
      ),
    });
    const alert = screen.getByRole('alert');
    expect(alert.textContent).toBe('Not allowed');
    const row = alert.parentElement as HTMLElement;
    const cancel = screen.getByRole('button', { name: 'Cancel' });
    const save = screen.getByRole('button', { name: 'Save' });
    expect(row.contains(cancel) && row.contains(save)).toBe(true);
    expect(alert.compareDocumentPosition(cancel) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(alert.compareDocumentPosition(save) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(row.contains(screen.getByRole('button', { name: 'Close' }))).toBe(false);
  });

  it('keeps the alert element while empty and not display none', () => {
    setup();
    const alert = screen.getByRole('alert');
    expect(alert.textContent).toBe('');
    expect(alert.hasAttribute('hidden')).toBe(false);
    expect(getComputedStyle(alert).display).not.toBe('none');
  });
});

describe('Opening', () => {
  it('calls showModal once on mount', () => {
    const spy = vi.spyOn(HTMLDialogElement.prototype, 'showModal');
    setup();
    expect(spy).toHaveBeenCalledTimes(1);
    expect(dialogEl().open).toBe(true);
  });

  it('opens once inside StrictMode without throwing', () => {
    const spy = vi.spyOn(HTMLDialogElement.prototype, 'showModal');
    render(
      <StrictMode>
        <Dialog
          title="Record mileage"
          onClose={() => {}}
          returnFocusTo={refTo(null)}
          focusFallback={() => {}}
          actions={<button type="button">Cancel</button>}
        >
          <input aria-label="Amount" />
        </Dialog>
      </StrictMode>,
    );
    expect(dialogEl().open).toBe(true);
    // the open guard keeps a second effect run from calling showModal on an open dialog
    expect(spy.mock.calls.length).toBeLessThanOrEqual(2);
    expect(screen.getAllByRole('dialog')).toHaveLength(1);
  });
});

describe('First field', () => {
  it('focuses the first field', () => {
    setup(
      { actions: <button type="button">Cancel</button> },
      <>
        <input aria-label="Amount" />
        <input aria-label="Date" />
      </>,
    );
    expect(document.activeElement).toBe(screen.getByLabelText('Amount'));
  });
});

describe('Dialog without fields', () => {
  it('focuses the first button, not Close', () => {
    setup(
      {
        actions: (
          <>
            <button type="button">Cancel</button>
            <button type="button">Confirm</button>
          </>
        ),
      },
      <p>Sure?</p>,
    );
    expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Cancel' }));
  });
});

describe('Dismissed by Escape', () => {
  it('calls onClose on a cancelable cancel event and prevents the default', () => {
    const { onClose } = setup();
    const e = cancelEvent();
    dialogEl().dispatchEvent(e);
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(e.defaultPrevented).toBe(true);
  });

  it('calls onBack instead of onClose when given', () => {
    const onBack = vi.fn();
    const { onClose } = setup({ onBack });
    const e = cancelEvent();
    dialogEl().dispatchEvent(e);
    expect(onBack).toHaveBeenCalledTimes(1);
    expect(onClose).not.toHaveBeenCalled();
    expect(e.defaultPrevented).toBe(true);
  });

  it('does nothing while busy', () => {
    const onBack = vi.fn();
    const { onClose } = setup({ busy: true, onBack });
    const e = cancelEvent();
    dialogEl().dispatchEvent(e);
    expect(onClose).not.toHaveBeenCalled();
    expect(onBack).not.toHaveBeenCalled();
    expect(e.defaultPrevented).toBe(true);
  });

  it('calls onClose when the browser closes it anyway (close event)', () => {
    const { onClose } = setup();
    dialogEl().dispatchEvent(new Event('close'));
    expect(onClose).toHaveBeenCalledTimes(1);
  });
});

describe('Backdrop click', () => {
  it('closes a clean, idle dialog when the target is the dialog element', () => {
    const { onClose } = setup();
    fireEvent.click(dialogEl());
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('does not close a dirty dialog', () => {
    const { onClose } = setup({ dirty: true });
    fireEvent.click(dialogEl());
    expect(onClose).not.toHaveBeenCalled();
  });

  it('does not close a busy dialog', () => {
    const { onClose } = setup({ busy: true });
    fireEvent.click(dialogEl());
    expect(onClose).not.toHaveBeenCalled();
  });

  it('never closes on a click inside the frame', () => {
    const { onClose } = setup();
    fireEvent.click(screen.getByRole('heading', { level: 2 }));
    fireEvent.click(screen.getByLabelText('Amount'));
    fireEvent.click(screen.getByRole('alert'));
    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(onClose).not.toHaveBeenCalled();
  });
});

describe('Close button', () => {
  it('calls onClose', () => {
    const { onClose } = setup();
    fireEvent.click(screen.getByRole('button', { name: 'Close' }));
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('is disabled while busy', () => {
    const { onClose } = setup({ busy: true });
    const close = screen.getByRole('button', { name: 'Close' }) as HTMLButtonElement;
    expect(close.disabled).toBe(true);
    fireEvent.click(close);
    expect(onClose).not.toHaveBeenCalled();
  });
});

describe('Focus back on unmount', () => {
  function opener(disabled = false) {
    const b = document.createElement('button');
    b.textContent = 'Record mileage';
    b.disabled = disabled;
    document.body.append(b);
    return b;
  }

  it('focuses returnFocusTo.current', () => {
    const o = opener();
    const { rerender, focusFallback } = setup({ returnFocusTo: refTo(o) });
    expect(document.activeElement).not.toBe(o);
    rerender(<></>);
    expect(document.activeElement).toBe(o);
    expect(focusFallback).not.toHaveBeenCalled();
    o.remove();
  });

  it('calls focusFallback when the opener was removed', () => {
    const o = opener();
    const { rerender, focusFallback } = setup({ returnFocusTo: refTo(o) });
    o.remove();
    rerender(<></>);
    expect(focusFallback).toHaveBeenCalledTimes(1);
  });

  it('calls focusFallback when the opener is disabled', () => {
    const o = opener();
    const { rerender, focusFallback } = setup({ returnFocusTo: refTo(o) });
    o.disabled = true;
    rerender(<></>);
    expect(focusFallback).toHaveBeenCalledTimes(1);
    expect(document.activeElement).not.toBe(o);
    o.remove();
  });

  it('leaves focus alone when the fallback target is no longer connected', () => {
    const title = document.createElement('h1');
    title.tabIndex = -1;
    document.body.append(title);
    const guarded = vi.fn(() => {
      if (title.isConnected) title.focus();
    });
    const { rerender } = setup({ returnFocusTo: refTo(null), focusFallback: guarded });
    title.remove();
    expect(() => rerender(<></>)).not.toThrow();
    expect(document.activeElement).not.toBe(title);
  });
});

describe('Title does not change', () => {
  it('keeps the title it opened with', () => {
    const { rerender, ui, all } = setup({ title: 'Cancel draft' });
    rerender(ui({ ...all, title: 'Cancel contract' }));
    expect(screen.getByRole('heading', { level: 2, name: 'Cancel draft' })).toBeTruthy();
    expect(screen.getByRole('dialog', { name: 'Cancel draft' })).toBeTruthy();
    expect(screen.queryByText('Cancel contract')).toBeNull();
  });
});

describe('Submit button', () => {
  it('submits the form from the action row through form={id}; no other action button submits', () => {
    const onSubmit = vi.fn((e: { preventDefault: () => void }) => e.preventDefault());
    render(
      <Dialog
        title="Record payment"
        onClose={() => {}}
        returnFocusTo={refTo(null)}
        focusFallback={() => {}}
        actions={
          <>
            <button type="button">Cancel</button>
            <button type="submit" form="payment-form">
              Save
            </button>
          </>
        }
      >
        <form id="payment-form" onSubmit={onSubmit} noValidate>
          <input aria-label="Amount" />
        </form>
      </Dialog>,
    );
    const save = screen.getByRole('button', { name: 'Save' }) as HTMLButtonElement;
    const form = document.getElementById('payment-form') as HTMLFormElement;
    // Enter in a field submits through the form's default button; jsdom has no implicit submission
    expect(save.form).toBe(form);
    fireEvent.click(save);
    expect(onSubmit).toHaveBeenCalledTimes(1);

    const row = screen.getByRole('alert').parentElement as HTMLElement;
    const submits = [...row.querySelectorAll('button')].filter((b) => b.type === 'submit');
    expect(submits).toEqual([save]);
    expect((screen.getByRole('button', { name: 'Cancel' }) as HTMLButtonElement).type).toBe(
      'button',
    );
    expect((screen.getByRole('button', { name: 'Close' }) as HTMLButtonElement).type).toBe(
      'button',
    );
  });
});
