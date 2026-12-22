import { expect } from 'vitest';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';

/** jsdom lacks what Radix Select calls on open; call once from a test setup file. */
export function installSelectPolyfills(): void {
  const proto = Element.prototype as unknown as Record<string, unknown>;
  proto.hasPointerCapture ??= () => false;
  proto.setPointerCapture ??= () => {};
  proto.releasePointerCapture ??= () => {};
  proto.scrollIntoView ??= () => {};
  globalThis.ResizeObserver ??= class {
    observe() {}
    unobserve() {}
    disconnect() {}
  };
}

export function open(trigger: HTMLElement) {
  fireEvent.pointerDown(trigger, { button: 0, pointerType: 'mouse' });
  fireEvent.mouseDown(trigger, { button: 0 });
  fireEvent.pointerUp(trigger, { button: 0, pointerType: 'mouse' });
  fireEvent.mouseUp(trigger, { button: 0 });
  fireEvent.click(trigger);
  // after a native-dialog test in the same file the pointer sequence can be swallowed: fall back to the keyboard
  if (trigger.getAttribute('aria-expanded') !== 'true')
    fireEvent.keyDown(trigger, { key: 'ArrowDown' });
}

/** Open a Select (the combobox button) and pick the option with this accessible name. */
export async function choose(trigger: HTMLElement, option: string | RegExp): Promise<void> {
  open(trigger);
  const list = await screen.findByRole('listbox');
  const item = within(list).getByRole('option', { name: option });
  // Base UI commits a click only when the press began on the item
  fireEvent.pointerDown(item, { button: 0, pointerType: 'mouse' });
  fireEvent.mouseDown(item, { button: 0 });
  fireEvent.pointerUp(item, { button: 0, pointerType: 'mouse' });
  fireEvent.mouseUp(item, { button: 0 });
  fireEvent.click(item);
  // the Select hands focus back to the trigger as the list unmounts: wait, so it cannot steal a later focus()
  await waitFor(() => expect(screen.queryByRole('listbox')).toBeNull(), { timeout: 4000 });
  await waitFor(() => expect(document.activeElement).toBe(trigger), { timeout: 4000 }).catch(
    () => {},
  ); // best effort
}

/** Names of all options of a Select; opens it, reads, closes it. */
export async function optionNames(trigger: HTMLElement): Promise<string[]> {
  open(trigger);
  const list = await screen.findByRole('listbox');
  const names = within(list)
    .queryAllByRole('option')
    .map((o) => o.textContent ?? '');
  fireEvent.keyDown(list, { key: 'Escape' });
  await waitFor(() => expect(screen.queryByRole('listbox')).toBeNull());
  return names;
}
