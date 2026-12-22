import { createElement, type ReactElement } from 'react';

// Strokes drawn for this project on a 24 grid; each value is a list of path `d` strings.
const paths: Record<string, string[]> = {
  car: ['M4 16v-4l2-5h12l2 5v4z', 'M4 12h16', 'M6.5 16v2M17.5 16v2', 'M7.5 14.5h.01M16.5 14.5h.01'],
  users: [
    'M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7z',
    'M2.5 20c0-3.5 2.9-6 6.5-6s6.5 2.5 6.5 6',
    'M16 4.5a3.5 3.5 0 0 1 0 6.5',
    'M18 14.3c2 .7 3.5 2.6 3.5 5.7',
  ],
  document: ['M6 3h8l4 4v14H6z', 'M14 3v4h4', 'M9 12h6M9 16h6'],
  calculator: [
    'M6 3h12v18H6z',
    'M9 7h6v3H9z',
    'M9 14h.01M12 14h.01M15 14h.01M9 17.5h.01M12 17.5h.01M15 17.5h.01',
  ],
  plus: ['M12 5v14M5 12h14'],
  search: ['M10.5 17a6.5 6.5 0 1 0 0-13 6.5 6.5 0 0 0 0 13z', 'M15.5 15.5 20 20'],
  'sign-out': ['M10 4H5v16h5', 'M9 12h11', 'M16 8l4 4-4 4'],
  'arrow-right': ['M4 12h15', 'M13 6l6 6-6 6'],
  'arrow-left': ['M20 12H5', 'M11 6l-6 6 6 6'],
  check: ['M5 12.5l4.5 4.5L19 7.5'],
  x: ['M6 6l12 12M18 6 6 18'],
  'chevron-down': ['M5 9l7 7 7-7'],
  'chevron-left': ['M15 5l-7 7 7 7'],
  'chevron-right': ['M9 5l7 7-7 7'],
  inbox: ['M4 13l2.5-7h11L20 13v6H4z', 'M4 13h5l1 2h4l1-2h5'],
  home: ['M4 11l8-7 8 7v9h-5v-6H9v6H4z'],
  settings: ['M4 7h9M17 7h3M4 17h3M11 17h9', 'M15 4.5v5M9 14.5v5'],
  bell: ['M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15z', 'M10 21h4'],
  sun: [
    'M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8z',
    'M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6 7 7M17 17l1.4 1.4M5.6 18.4 7 17M17 7l1.4-1.4',
  ],
  moon: ['M20 14.5A8 8 0 0 1 9.5 4 8 8 0 1 0 20 14.5z'],
  wrench: ['M14.5 6.5a4 4 0 0 0 4.8 4.8L20 12l-8 8a2.1 2.1 0 0 1-3-3l8-8-.5-.5a4 4 0 0 0-2.5-2z'],
  'arrow-up-right': ['M7 17 17 7', 'M8 7h9v9'],
  receipt: ['M6 3h12v18l-3-2-3 2-3-2-3 2z', 'M9 8h6M9 12h6'],
};

export const iconNames = Object.keys(paths);

export function Icon({ name, title }: { name?: string; title?: string }): ReactElement | null {
  const d = name !== undefined && Object.hasOwn(paths, name) ? paths[name] : undefined;
  if (!d) return null;
  return createElement(
    'svg',
    {
      viewBox: '0 0 24 24',
      fill: 'none',
      stroke: 'currentColor',
      strokeWidth: 1.75,
      strokeLinecap: 'round',
      strokeLinejoin: 'round',
      className: 'icon',
      ...(title
        ? { role: 'img', 'aria-label': title }
        : { 'aria-hidden': 'true', focusable: 'false' }),
    },
    d.map((p) => createElement('path', { key: p, d: p })),
  );
}

// The erp-lab mark on a 64 grid, filled with the current text colour. Same contract as Icon for `title`.
export function Logo({ title }: { title?: string }): ReactElement {
  return createElement(
    'svg',
    {
      viewBox: '0 0 64 64',
      className: 'logo',
      ...(title
        ? { role: 'img', 'aria-label': title }
        : { 'aria-hidden': 'true', focusable: 'false' }),
    },
    createElement('path', {
      fill: 'currentColor',
      fillRule: 'evenodd',
      d: 'M23 13a19 19 0 1 0 13.4 32.5l-5-5A12 12 0 0 1 11.6 35.5H44v6h6.5v-4H56v4h6v-10H41.8A19 19 0 0 0 23 13Zm0 7a12 12 0 0 1 11.4 8.5H11.6A12 12 0 0 1 23 20Z',
    }),
  );
}
