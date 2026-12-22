import { render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { Icon } from '../src/index.ts';

const names = [
  'car',
  'users',
  'document',
  'calculator',
  'plus',
  'search',
  'sign-out',
  'arrow-left',
  'check',
  'x',
  'receipt',
  'home',
  'bell',
  'settings',
  'sun',
  'moon',
  'wrench',
  'arrow-up-right',
];

it('Decorative by default', () => {
  const { container } = render(<Icon name="plus" />);
  const svg = container.querySelector('svg')!;
  expect(svg.getAttribute('aria-hidden')).toBe('true');
  expect(svg.getAttribute('focusable')).toBe('false');
  expect(svg.getAttribute('viewBox')).toBe('0 0 24 24');
  expect(svg.getAttribute('stroke')).toBe('currentColor');
  expect(svg.getAttribute('fill')).toBe('none');
  expect(svg.getAttribute('stroke-width')).toBe('1.75');
});

it('Labelled icon', () => {
  render(<Icon name="check" title="Approved" />);
  expect(screen.getByRole('img', { name: 'Approved' }).tagName.toLowerCase()).toBe('svg');
});

it.each(names)('Required icon %s renders an svg', (name) => {
  const { container } = render(<Icon name={name} />);
  expect(container.querySelector('svg')).not.toBeNull();
  expect(container.querySelector('svg')!.children.length).toBeGreaterThan(0);
});

it('Unknown or missing name: unknown', () => {
  const { container } = render(<Icon name="rocket" />);
  expect(container.innerHTML).toBe('');
});

it('Unknown or missing name: missing', () => {
  const { container } = render(<Icon />);
  expect(container.innerHTML).toBe('');
});
