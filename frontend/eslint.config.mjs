import js from '@eslint/js';
import { defineConfig } from 'eslint/config';
import tseslint from 'typescript-eslint';
import sonarjs from 'eslint-plugin-sonarjs';
import jsxA11y from 'eslint-plugin-jsx-a11y';
import reactHooks from 'eslint-plugin-react-hooks';
import prettier from 'eslint-config-prettier';
import globals from 'globals';

const frontend = ['shell/**/*.{ts,tsx}', 'remotes/**/*.{ts,tsx}'];

// One root flat config for the whole workspace.
export default defineConfig(
  {
    ignores: [
      '**/dist/**',
      '**/coverage/**',
      '**/node_modules/**',
      '**/playwright-report/**',
      '**/test-results/**',
    ],
  },
  js.configs.recommended,
  tseslint.configs.recommended,
  {
    plugins: { sonarjs },
    rules: {
      '@typescript-eslint/no-explicit-any': 'error',
      '@typescript-eslint/no-unused-vars': ['error', { argsIgnorePattern: '^_' }],
      'sonarjs/cognitive-complexity': ['error', 10],
    },
  },
  {
    files: frontend,
    extends: [reactHooks.configs.flat.recommended],
    languageOptions: { globals: globals.browser },
  },
  {
    files: frontend,
    ...jsxA11y.flatConfigs.recommended,
  },
  {
    files: [
      '*.{mjs,ts}',
      'e2e/**',
      'screenshots/**',
      '**/rspack.config.*',
      '**/playwright.config.*',
      '**/vitest.config.*',
    ],
    languageOptions: { globals: globals.node },
  },
  prettier,
);
