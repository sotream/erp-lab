import type { ReactNode } from 'react';
import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Facts } from '../src/index.ts';

describe('Facts', () => {
  const items: [string, ReactNode][] = [
    ['VIN', 'WVW123'],
    ['Status', <strong key="s">In stock</strong>],
    ['Mileage', '1200 km'],
  ];

  it('renders a dl with the prefix class', () => {
    const { container } = render(<Facts prefix="demo" items={items} />);
    const dl = container.firstElementChild!;
    expect(dl.tagName).toBe('DL');
    expect(dl.classList.contains('demo-facts')).toBe(true);
  });

  it('renders one dt/dd pair per item in order', () => {
    const { container } = render(<Facts prefix="demo" items={items} />);
    expect([...container.querySelectorAll('dt')].map((e) => e.textContent)).toEqual([
      'VIN',
      'Status',
      'Mileage',
    ]);
    expect([...container.querySelectorAll('dd')].map((e) => e.textContent)).toEqual([
      'WVW123',
      'In stock',
      '1200 km',
    ]);
  });

  it('renders a ReactNode value as given', () => {
    const { container } = render(<Facts prefix="demo" items={items} />);
    expect(container.querySelector('dd > strong')?.textContent).toBe('In stock');
  });
});
