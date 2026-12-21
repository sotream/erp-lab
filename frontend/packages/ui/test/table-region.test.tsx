import { render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { TableRegion } from '../src/index.ts';

let widths = { scroll: 0, client: 0 };

beforeEach(() => {
  widths = { scroll: 0, client: 0 };
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe() {}
      unobserve() {}
      disconnect() {}
    },
  );
  Object.defineProperty(HTMLElement.prototype, 'scrollWidth', {
    configurable: true,
    get: () => widths.scroll,
  });
  Object.defineProperty(HTMLElement.prototype, 'clientWidth', {
    configurable: true,
    get: () => widths.client,
  });
});
afterEach(() => {
  vi.unstubAllGlobals();
  delete (HTMLElement.prototype as unknown as Record<string, unknown>).scrollWidth;
  delete (HTMLElement.prototype as unknown as Record<string, unknown>).clientWidth;
});

const ui = (busy?: boolean) => (
  <TableRegion prefix="demo" caption="Vehicles" busy={busy}>
    <tbody>
      <tr>
        <td>VIN</td>
      </tr>
    </tbody>
  </TableRegion>
);

describe('TableRegion', () => {
  it('Captions and headers: the table is named by its caption', () => {
    render(ui());
    expect(screen.getByRole('table', { name: 'Vehicles' })).toBeTruthy();
  });

  it('the caption is visually hidden', () => {
    render(ui());
    const caption = screen.getByText('Vehicles');
    expect(caption.tagName).toBe('CAPTION');
    expect(caption.classList.contains('visually-hidden')).toBe(true);
  });

  it('aria-busy follows busy', () => {
    const { rerender } = render(ui(true));
    expect(screen.getByRole('table').getAttribute('aria-busy')).toBe('true');
    rerender(ui(false));
    expect(screen.getByRole('table').getAttribute('aria-busy')).toBe('false');
  });

  it('Overflowing table: a wrapper that overflows is a focusable region named by the caption', () => {
    widths = { scroll: 800, client: 300 };
    render(ui());
    const region = screen.getByRole('region', { name: 'Vehicles' });
    expect(region.getAttribute('tabindex')).toBe('0');
  });

  it('Overflowing table: a table that fits has no role, name or tab stop', () => {
    widths = { scroll: 300, client: 300 };
    const { container } = render(ui());
    expect(screen.queryByRole('region')).toBeNull();
    const wrap = container.querySelector('.demo-table-wrap')!;
    expect(wrap).not.toBeNull();
    expect(wrap.hasAttribute('role')).toBe(false);
    expect(wrap.hasAttribute('aria-labelledby')).toBe(false);
    expect(wrap.hasAttribute('tabindex')).toBe(false);
  });

  it('wrapper and table carry the prefix classes', () => {
    const { container } = render(ui());
    expect(container.querySelector('div.demo-table-wrap > table.demo-table')).not.toBeNull();
  });
});
