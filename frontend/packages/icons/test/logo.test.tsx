import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { Logo } from '../src/index.ts';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../../../..');
const copies = [
  'frontend/shell/public/favicon.svg',
  'docs/images/logo.svg',
  'infra/keycloak/themes/erp-lab/login/template.ftl',
];

function read(file: string): string {
  try {
    return readFileSync(resolve(root, file), 'utf8');
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === 'ENOENT') expect.fail(`${file} is missing`);
    throw error;
  }
}

function logoPath(): string {
  expect(Logo, 'Logo is exported from @erp/icons').toBeTypeOf('function');
  const { container } = render(<Logo />);
  return container.querySelector('path')!.getAttribute('d')!;
}

it('Logo is decorative by default', () => {
  expect(Logo, 'Logo is exported from @erp/icons').toBeTypeOf('function');
  const { container } = render(<Logo />);
  const svg = container.querySelector('svg')!;
  expect(svg.getAttribute('viewBox')).toBe('0 0 64 64');
  expect(svg.querySelectorAll('path')).toHaveLength(1);
  const path = svg.querySelector('path')!;
  expect(path.getAttribute('fill') ?? svg.getAttribute('fill')).toBe('currentColor');
  expect(svg.getAttribute('aria-hidden')).toBe('true');
  expect(svg.getAttribute('focusable')).toBe('false');
});

it('Mark with a title', () => {
  expect(Logo, 'Logo is exported from @erp/icons').toBeTypeOf('function');
  render(<Logo title="erp-lab" />);
  expect(screen.getByRole('img', { name: 'erp-lab' }).tagName.toLowerCase()).toBe('svg');
});

it.each(copies)('Copies stay in sync: %s', (file) => {
  const d = logoPath();
  const copy = read(file);
  expect(copy.includes(`d="${d}"`), `${file} has a different path than Logo`).toBe(true);
});

it('README copy works on any theme', () => {
  const svg = read('docs/images/logo.svg');
  expect(svg).not.toContain('currentColor');
  expect(svg).toMatch(/prefers-color-scheme:\s*dark/);
});
