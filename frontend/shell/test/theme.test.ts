import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { applyTheme, initialTheme, THEME_KEY } from '../src/theme';

const system = (dark: boolean) =>
  vi.stubGlobal(
    'matchMedia',
    vi.fn((q: string) => ({ matches: dark && q.includes('dark') })),
  );

beforeEach(() => localStorage.clear());
afterEach(() => vi.unstubAllGlobals());

it('Follows the system preference when nothing is saved', () => {
  system(true);
  expect(initialTheme()).toBe('dark');
  system(false);
  expect(initialTheme()).toBe('light');
});

it('A saved choice beats the system preference', () => {
  system(true);
  localStorage.setItem(THEME_KEY, 'light');
  expect(initialTheme()).toBe('light');
});

it('Ignores a garbage saved value', () => {
  system(false);
  localStorage.setItem(THEME_KEY, 'purple');
  expect(initialTheme()).toBe('light');
});

it('applyTheme sets data-theme and saves only on request', () => {
  applyTheme('dark');
  expect(document.documentElement.dataset.theme).toBe('dark');
  expect(localStorage.getItem(THEME_KEY)).toBeNull();
  applyTheme('light', true);
  expect(document.documentElement.dataset.theme).toBe('light');
  expect(localStorage.getItem(THEME_KEY)).toBe('light');
});
