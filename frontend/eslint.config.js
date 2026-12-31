import js from '@eslint/js';
import globals from 'globals';
import tsPlugin from '@typescript-eslint/eslint-plugin';
import reactHooks from 'eslint-plugin-react-hooks';
import reactRefresh from 'eslint-plugin-react-refresh';

/**
 * ESLint 9 flat config for the Vite + React 19 + TypeScript frontend.
 *
 * The `recommended-latest` / `flat/*` entries are the flat-config shapes of each plugin; the
 * plain `recommended` keys those plugins also expose are still eslintrc-style (plugins as a
 * string array) and are silently ignored by a flat config, so they are deliberately not used.
 */
export default [
  {
    ignores: ['dist/**', 'coverage/**', 'node_modules/**'],
  },
  js.configs.recommended,
  ...tsPlugin.configs['flat/recommended'],
  {
    files: ['**/*.{ts,tsx}'],
    languageOptions: {
      ecmaVersion: 2020,
      sourceType: 'module',
      globals: globals.browser,
      parserOptions: {
        ecmaFeatures: { jsx: true },
      },
    },
  },
  reactHooks.configs['recommended-latest'],
  reactRefresh.configs.vite,
  {
    // `scripts/` holds standalone Node load-test harnesses, not browser code. ESLint's flat
    // config lints `.mjs` by default, so these need the Node globals declared or `no-undef`
    // flags `process`, `console`, `fetch` and `setTimeout` in otherwise correct scripts.
    files: ['scripts/**/*.{js,mjs,cjs}'],
    languageOptions: {
      globals: globals.node,
    },
  },
];
