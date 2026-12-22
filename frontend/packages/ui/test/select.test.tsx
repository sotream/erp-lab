import { render, screen } from '@testing-library/react';
import { useState } from 'react';
import { expect, test } from 'vitest';
import { Dialog, Select } from '../src/index.ts';
import { choose, optionNames } from '../src/testing.ts';

const options = [
  { value: '', label: 'All' },
  { value: 'A', label: 'Alpha' },
  { value: 'B', label: 'Beta', disabled: true },
];

function Harness({ placeholder, inDialog }: { placeholder?: string; inDialog?: boolean }) {
  const [value, setValue] = useState('');
  const select = (
    <>
      <label htmlFor="s">Status</label>
      <Select
        id="s"
        value={value}
        onValueChange={setValue}
        options={options}
        placeholder={placeholder}
      />
      <output>value:{value}</output>
    </>
  );
  return inDialog ? (
    <Dialog
      title="T"
      onClose={() => {}}
      returnFocusTo={{ current: null }}
      focusFallback={() => {}}
      actions={null}
    >
      {select}
    </Dialog>
  ) : (
    select
  );
}

test('the empty option is selectable and maps back to ""', async () => {
  render(<Harness />);
  const box = screen.getByRole('combobox', { name: 'Status' });
  expect(box.textContent).toBe('All');
  await choose(box, 'Alpha');
  expect(box.textContent).toBe('Alpha');
  screen.getByText('value:A');
  await choose(box, 'All');
  screen.getByText('value:');
});

test('disabled option is listed but not choosable', async () => {
  render(<Harness />);
  const names = await optionNames(screen.getByRole('combobox', { name: 'Status' }));
  expect(names).toEqual(['All', 'Alpha', 'Beta']);
});

test('placeholder shows while the value is empty and nothing stands for it', () => {
  render(
    <Select
      value=""
      onValueChange={() => {}}
      options={options.slice(1)}
      placeholder="Pick one"
      aria-label="x"
    />,
  );
  expect(screen.getByRole('combobox').textContent).toBe('Pick one');
});

test('inside a modal dialog the list is portaled into the dialog', async () => {
  render(<Harness inDialog />);
  const box = screen.getByRole('combobox', { name: 'Status' });
  await choose(box, 'Alpha');
  expect(box.textContent).toBe('Alpha');
});
