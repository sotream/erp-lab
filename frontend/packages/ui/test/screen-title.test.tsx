/**
 * Contract under test (design D4, D5), imported from ../src/index.ts:
 *   useScreenTitle(title: string): { titleRef: (el: HTMLElement | null) => void; focusTitle: () => void }
 *     - sets document.title to `${title} · erp-lab` (callers pass "Loading: Vehicle · Fleet" etc.; the hook adds
 *       only the app suffix. Assumption, the design does not say who adds the Loading:/Error: prefix.)
 *     - titleRef is a callback ref for the screen <h1>; sets tabIndex=-1
 *     - module-level navigation state: first load never focuses; a pathname change focuses the h1 (also when it
 *       mounts later, and a later h1 for the same key while focus is on body or a previous h1); a query-only
 *       change, same-path re-render, a second hook instance on the same key and StrictMode re-runs do not.
 *   useOverflow(ref: RefObject<HTMLElement | null>): boolean
 *     - true while scrollWidth > clientWidth, updated via ResizeObserver.
 * Module state is module-level, so every test loads fresh copies of react, react-router and ../src.
 */
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

async function load() {
  vi.resetModules();
  const React = await import('react');
  const rtl = await import('@testing-library/react');
  const router = await import('react-router');
  const ui = await import('../src/index.ts');
  const { useScreenTitle, useOverflow } = ui;
  let navigate: (to: string) => void = () => {};
  let api: ReturnType<typeof useScreenTitle> = {} as ReturnType<typeof useScreenTitle>;
  const Nav = () => {
    navigate = router.useNavigate();
    return null;
  };
  const Screen = ({
    title = 'Vehicles',
    withH1 = true,
    text,
  }: {
    title?: string;
    withH1?: boolean;
    text?: string;
  }) => {
    api = useScreenTitle(title);
    return withH1 ? <h1 ref={api.titleRef}>{text ?? title}</h1> : null;
  };
  const Second = ({ title = 'Vehicles' }: { title?: string }) => {
    useScreenTitle(title);
    return null;
  };
  const mount = (node: ReactNode, { strict = false, at = '/a' } = {}) => {
    const Wrapper = ({ children }: { children: ReactNode }) => {
      const tree = (
        <router.MemoryRouter initialEntries={[at]}>
          <Nav />
          {children}
        </router.MemoryRouter>
      );
      return strict ? <React.StrictMode>{tree}</React.StrictMode> : tree;
    };
    return rtl.render(node, { wrapper: Wrapper });
  };
  const go = (to: string) => rtl.act(() => navigate(to));
  return { React, rtl, router, useOverflow, Screen, Second, mount, go, api: () => api };
}

let focusSpy: ReturnType<typeof vi.spyOn>;
let cleanupLoaded: (() => void) | undefined;
beforeEach(() => {
  document.title = '';
  focusSpy = vi.spyOn(HTMLElement.prototype, 'focus');
});
afterEach(() => {
  cleanupLoaded?.();
  vi.restoreAllMocks();
});
const setup = async () => {
  const l = await load();
  cleanupLoaded = l.rtl.cleanup;
  return l;
};

describe('document title', () => {
  it('sets the title to "<title> · erp-lab"', async () => {
    const { Screen, mount } = await setup();
    mount(<Screen title="Vehicles · Fleet" />);
    expect(document.title).toBe('Vehicles · Fleet · erp-lab');
  });

  it('keeps the Loading: prefix in the title while loading', async () => {
    const { Screen, mount } = await setup();
    mount(<Screen title="Loading: Vehicle · Fleet" />);
    expect(document.title).toBe('Loading: Vehicle · Fleet · erp-lab');
  });

  it('keeps the Error: prefix in the title when the load failed', async () => {
    const { Screen, mount } = await setup();
    mount(<Screen title="Error: Vehicle · Fleet" />);
    expect(document.title).toBe('Error: Vehicle · Fleet · erp-lab');
  });

  it('follows the title when it changes', async () => {
    const { Screen, mount } = await setup();
    const { rerender } = mount(<Screen title="Loading: Vehicle · Fleet" />);
    expect(document.title).toBe('Loading: Vehicle · Fleet · erp-lab');
    rerender(<Screen title="Golf · Fleet" />);
    expect(document.title).toBe('Golf · Fleet · erp-lab');
  });

  it('makes the h1 programmatically focusable with tabIndex -1', async () => {
    const { Screen, mount, rtl } = await setup();
    mount(<Screen />);
    expect(rtl.screen.getByRole('heading', { level: 1 }).tabIndex).toBe(-1);
  });
});

describe('focus after navigation', () => {
  it('does not focus the h1 on first load', async () => {
    const { Screen, mount, rtl } = await setup();
    mount(<Screen />);
    expect(document.activeElement).toBe(document.body);
    expect(rtl.screen.getByRole('heading', { level: 1 })).not.toBe(document.activeElement);
  });

  it('focuses the h1 after an in-app navigation to another path', async () => {
    const { Screen, mount, go, rtl } = await setup();
    mount(<Screen />);
    await go('/b');
    expect(rtl.screen.getByRole('heading', { level: 1 })).toBe(document.activeElement);
  });

  it('waits for the h1 to mount after navigation', async () => {
    const { Screen, mount, go, rtl } = await setup();
    const { rerender } = mount(<Screen withH1={false} />);
    await go('/b');
    expect(document.activeElement).toBe(document.body);
    rerender(<Screen withH1 />);
    expect(rtl.screen.getByRole('heading', { level: 1 })).toBe(document.activeElement);
  });

  it('does not focus on a query-only change', async () => {
    const { Screen, mount, go } = await setup();
    mount(<Screen />);
    await go('/a?page=2');
    expect(document.activeElement).toBe(document.body);
    expect(focusSpy).not.toHaveBeenCalled();
  });

  it('does not focus on a re-render on the same path', async () => {
    const { Screen, mount } = await setup();
    const { rerender } = mount(<Screen text="one" />);
    rerender(<Screen text="two" />);
    expect(focusSpy).not.toHaveBeenCalled();
  });

  it('does not steal focus back after it was applied once', async () => {
    const { Screen, mount, go, rtl } = await setup();
    const { rerender } = mount(
      <>
        <Screen />
        <input aria-label="Filter" />
      </>,
    );
    await go('/b');
    const filter = rtl.screen.getByRole('textbox', { name: 'Filter' });
    filter.focus();
    rerender(
      <>
        <Screen text="Golf" />
        <input aria-label="Filter" />
      </>,
    );
    expect(document.activeElement).toBe(filter);
  });

  it('focuses once when two hook instances see the same location key', async () => {
    const { Screen, Second, mount, go, rtl } = await setup();
    mount(
      <>
        <Screen />
        <Second />
      </>,
    );
    await go('/b');
    expect(rtl.screen.getByRole('heading', { level: 1 })).toBe(document.activeElement);
    expect(focusSpy).toHaveBeenCalledTimes(1);
  });

  it('does not focus on first load under StrictMode', async () => {
    const { Screen, mount } = await setup();
    mount(<Screen />, { strict: true });
    expect(focusSpy).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(document.body);
  });

  it('focuses once on navigation under StrictMode', async () => {
    const { Screen, mount, go, rtl } = await setup();
    mount(<Screen />, { strict: true });
    await go('/b');
    expect(rtl.screen.getByRole('heading', { level: 1 })).toBe(document.activeElement);
    expect(focusSpy).toHaveBeenCalledTimes(1);
  });

  it('lets a second h1 for the same navigation take focus while it is on the previous h1', async () => {
    const { mount, go, rtl } = await setup();
    const ui = await import('../src/index.ts');
    const Fallback = () => {
      const { titleRef } = ui.useScreenTitle('Fleet');
      return <h1 ref={titleRef}>Fleet</h1>;
    };
    const Remote = () => {
      const { titleRef } = ui.useScreenTitle('Vehicles');
      return <h1 ref={titleRef}>Vehicles</h1>;
    };
    const { rerender } = mount(<Fallback />);
    await go('/b');
    expect(rtl.screen.getByRole('heading', { level: 1, name: 'Fleet' })).toBe(
      document.activeElement,
    );
    rerender(<Remote />);
    expect(rtl.screen.getByRole('heading', { level: 1, name: 'Vehicles' })).toBe(
      document.activeElement,
    );
  });

  it('focusTitle focuses the h1 on demand', async () => {
    const { Screen, mount, api, rtl } = await setup();
    mount(<Screen />);
    expect(document.activeElement).toBe(document.body);
    rtl.act(() => api().focusTitle());
    expect(rtl.screen.getByRole('heading', { level: 1 })).toBe(document.activeElement);
  });
});

describe('useOverflow', () => {
  let observers: { cb: () => void; target?: Element }[];
  beforeEach(() => {
    observers = [];
    vi.stubGlobal(
      'ResizeObserver',
      class {
        entry: { cb: () => void; target?: Element };
        constructor(cb: () => void) {
          this.entry = { cb };
          observers.push(this.entry);
        }
        observe(t: Element) {
          this.entry.target = t;
        }
        unobserve() {}
        disconnect() {}
      },
    );
  });
  afterEach(() => vi.unstubAllGlobals());

  const size = (el: Element, scrollWidth: number, clientWidth: number) => {
    Object.defineProperty(el, 'scrollWidth', { configurable: true, value: scrollWidth });
    Object.defineProperty(el, 'clientWidth', { configurable: true, value: clientWidth });
  };

  async function mountOverflow(scrollWidth: number, clientWidth: number) {
    const l = await setup();
    const { React } = l;
    const Probe = () => {
      const ref = React.useRef<HTMLDivElement>(null);
      const overflow = l.useOverflow(ref);
      return (
        <div
          data-testid="wrap"
          data-overflow={String(overflow)}
          ref={(el) => {
            ref.current = el;
            if (el) size(el, scrollWidth, clientWidth);
          }}
        />
      );
    };
    l.mount(<Probe />);
    return { ...l, wrap: l.rtl.screen.getByTestId('wrap') };
  }

  it('reports overflow true when scrollWidth exceeds clientWidth', async () => {
    const { wrap, rtl } = await mountOverflow(600, 300);
    await rtl.act(async () => observers.forEach((o) => o.cb()));
    expect(wrap.dataset.overflow).toBe('true');
  });

  it('reports overflow false when the content fits', async () => {
    const { wrap, rtl } = await mountOverflow(300, 300);
    await rtl.act(async () => observers.forEach((o) => o.cb()));
    expect(wrap.dataset.overflow).toBe('false');
  });

  it('flips with the element width when the observer fires', async () => {
    const { wrap, rtl } = await mountOverflow(600, 300);
    await rtl.act(async () => observers.forEach((o) => o.cb()));
    expect(wrap.dataset.overflow).toBe('true');
    size(wrap, 600, 1280);
    await rtl.act(async () => observers.forEach((o) => o.cb()));
    expect(wrap.dataset.overflow).toBe('false');
  });
});
