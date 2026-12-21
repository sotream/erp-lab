// Contract, calculator at `/contracts/calculator` (POST /api/quotes, nothing else is written):
// - Fields by label: "List price", "Down payment", "Term (months)", "Residual percent", "Km per year" and an
//   optional "Start date" (omitted from the body when empty). Button "Calculate" submits.
// - Request body: {listPrice, downPayment, termMonths, residualPercent, kmPerYear[, startDate]}; numeric values are
//   compared with Number(), so strings or numbers both pass.
// - Result: an element with the text "Monthly payment" whose parent also holds the amount; likewise "Residual
//   value", "Total payments", "Total interest" and "Rate" (not asserted beyond the monthly payment).
// - Schedule: a `table` named "Schedule", column headers Due date, Payment, Interest, Principal, Balance, one body
//   row per instalment.
// - A field error is an element referenced by the input's aria-describedby; the input is aria-invalid="true".
import { fireEvent, screen, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import { credit, errorOf, json, mockApi, problem, quote, renderApp } from './helpers';

function fill(label: string | RegExp, value: string) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
}

async function enterWorkedExample() {
  fill(/list price/i, '24000.00');
  fill(/down payment/i, '4800.00');
  fill(/term/i, '48');
  fill(/residual percent/i, '30');
  fill(/km per year/i, '15000');
}

const calculate = () => fireEvent.click(screen.getByRole('button', { name: /^calculate/i }));

test('Quote the worked example', async () => {
  const calls = mockApi(() => json(quote), credit);
  await renderApp('/contracts/calculator');
  await enterWorkedExample();
  calculate();
  const label = await screen.findByText('Monthly payment');
  expect(label.parentElement!.textContent).toContain('316.67');
  const table = await screen.findByRole('table', { name: 'Schedule' });
  const rows = within(table).getAllByRole('row').slice(1);
  expect(rows).toHaveLength(48);
  expect(within(rows[0]!).getByText('94.40')).toBeTruthy();
  expect(within(rows[47]!).getByText('7200.00')).toBeTruthy();
  const post = calls.find((c) => c.path === '/api/quotes')!;
  expect(post.method).toBe('POST');
  expect(Number(post.body!.listPrice)).toBe(24000);
  expect(Number(post.body!.downPayment)).toBe(4800);
  expect(Number(post.body!.termMonths)).toBe(48);
  expect(Number(post.body!.residualPercent)).toBe(30);
  expect(Number(post.body!.kmPerYear)).toBe(15000);
  expect(calls.every((c) => c.method === 'POST' && c.path === '/api/quotes')).toBe(true);
});

test('Field errors', async () => {
  mockApi(() =>
    problem(422, { errors: [{ field: 'residualPercent', message: 'Must be at most 90' }] }),
  );
  await renderApp('/contracts/calculator');
  await enterWorkedExample();
  fill(/residual percent/i, '95');
  calculate();
  await screen.findByText(/must be at most 90/i);
  const residual = screen.getByLabelText(/residual percent/i) as HTMLInputElement;
  expect(residual.getAttribute('aria-invalid')).toBe('true');
  expect(errorOf(residual)).toMatch(/at most 90/);
  expect((screen.getByLabelText(/list price/i) as HTMLInputElement).value).toBe('24000.00');
  expect((screen.getByLabelText(/down payment/i) as HTMLInputElement).value).toBe('4800.00');
  expect((screen.getByLabelText(/term/i) as HTMLInputElement).value).toBe('48');
  expect((screen.getByLabelText(/km per year/i) as HTMLInputElement).value).toBe('15000');
  expect(errorOf(screen.getByLabelText(/down payment/i))).not.toMatch(/at most 90/);
});
