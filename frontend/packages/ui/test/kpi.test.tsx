import { render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { Kpi, KpiStrip, SegmentBar, Sparkline } from '../src/Kpi.tsx';

describe('KpiStrip', () => {
  beforeEach(() => {
    vi.stubGlobal('matchMedia', () => ({ matches: true })); // prefers-reduced-motion: reduce
  });

  it('names each figure: label, final value and chip text', () => {
    render(
      <KpiStrip label="Fleet summary">
        <Kpi label="Vehicles" value={12} chip={{ text: '2 in service', tone: 'warning' }} />
      </KpiStrip>,
    );
    expect(screen.getByRole('term')).toHaveProperty('textContent', 'Vehicles');
    // jsdom has no matchMedia: no animation, the value is final at once
    expect(screen.getByText('12')).toBeTruthy();
    expect(screen.getByText('2 in service').dataset.tone).toBe('warning');
  });

  it('formats the value', () => {
    render(
      <dl>
        <Kpi label="Mileage" value={1500} format={(n) => `${n} km`} />
      </dl>,
    );
    expect(screen.getByText('1500 km')).toBeTruthy();
  });
});

describe('SegmentBar', () => {
  it('names and counts every segment in text, zero included', () => {
    render(
      <SegmentBar
        segments={[
          { label: 'Paid', value: 3, tone: 'success' },
          { label: 'Void', value: 0, tone: 'neutral' },
        ]}
      />,
    );
    const items = screen.getAllByRole('listitem').map((li) => li.textContent);
    expect(items).toEqual(['Paid 3', 'Void 0']);
  });
});

describe('Sparkline', () => {
  it('is decoration and needs two points', () => {
    const { container, rerender } = render(<Sparkline values={[1, 3, 2]} />);
    expect(container.querySelector('svg')?.getAttribute('aria-hidden')).toBe('true');
    rerender(<Sparkline values={[1]} />);
    expect(container.querySelector('svg')).toBeNull();
  });
});
