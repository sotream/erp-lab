// "Icons on primary actions" (Fleet): "Add vehicle" and "Back to list" carry an svg and keep their text name.
import { screen } from '@testing-library/react';
import { expect, test } from 'vitest';
import { golf, json, mockApi, page, problem, renderApp } from './helpers';

test('Fleet actions: Add vehicle shows an icon', async () => {
  mockApi(() => json(page([golf])));
  await renderApp('/fleet');
  const link = await screen.findByRole('link', { name: 'Add vehicle' });
  expect(link.querySelector('svg')).not.toBeNull();
});

test('Fleet actions: Back to list shows an icon', async () => {
  mockApi(() => problem(404));
  await renderApp(`/fleet/${golf.id}`);
  const link = await screen.findByRole('link', { name: /back to list/i });
  expect(link.querySelector('svg')).not.toBeNull();
});
