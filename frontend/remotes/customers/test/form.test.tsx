// Contract, register form at `/customers/new` (heading "Register customer"):
// - Radio group "Person" / "Company" (radios named "Person" and "Company"), Person selected by default.
// - Person labels: First name, Last name, Date of birth (type=date, value yyyy-mm-dd), Email.
//   Company labels: Company name, Registration number, Email.
// - One submit button named /^register/i. POST /api/customers with JSON
//   {kind:'PERSON', firstName, lastName, dateOfBirth, email} or {kind:'COMPANY', companyName, registrationNumber, email}.
// - 422 with {errors:[{field,message}]}: message next to the field (aria-describedby, aria-invalid), values kept.
// - Success: 201 + customer body -> location /customers/<id>, detail shows the name.
import { fireEvent, screen } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  errorOf,
  json,
  mockApi,
  olena,
  page,
  problem,
  renderApp,
  where,
  type Call,
} from './helpers';

const fill = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });

function fillPerson(dob = '1990-04-12') {
  fill('First name', 'Olena');
  fill('Last name', 'Koval');
  fill('Date of birth', dob);
  fill('Email', 'olena@example.com');
}

const submit = () => screen.getByRole('button', { name: /^register/i });
const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');

test('Register a person', async () => {
  const calls = mockApi((c) => {
    if (c.method === 'POST') return json(olena, 201);
    if (c.path === `/api/customers/${olena.id}`) return json(olena);
    return json(page([]));
  });
  await renderApp('/customers/new');
  expect(screen.getByRole('heading', { name: 'Register customer' })).toBeTruthy();
  fillPerson();
  fireEvent.click(submit());
  expect(await screen.findByText('Olena Koval')).toBeTruthy();
  expect(where()).toBe(`/customers/${olena.id}`);
  expect(posts(calls)).toHaveLength(1);
  expect(posts(calls)[0]!.path).toBe('/api/customers');
  expect(posts(calls)[0]!.body).toEqual({
    kind: 'PERSON',
    firstName: 'Olena',
    lastName: 'Koval',
    dateOfBirth: '1990-04-12',
    email: 'olena@example.com',
  });
});

test('Register a company', async () => {
  const calls = mockApi(() => problem(500));
  await renderApp('/customers/new');
  fireEvent.click(screen.getByRole('radio', { name: 'Company' }));
  fill('Company name', 'Nordlicht Logistik GmbH');
  fill('Registration number', 'HRB 123456');
  fill('Email', 'fleet@nordlicht.example');
  fireEvent.click(submit());
  await screen.findByRole('alert');
  expect(posts(calls)[0]!.body).toEqual({
    kind: 'COMPANY',
    companyName: 'Nordlicht Logistik GmbH',
    registrationNumber: 'HRB 123456',
    email: 'fleet@nordlicht.example',
  });
});

test('Field errors', async () => {
  mockApi(() =>
    problem(422, { errors: [{ field: 'dateOfBirth', message: 'Must be at least 18 years old' }] }),
  );
  await renderApp('/customers/new');
  fillPerson('2015-01-01');
  fireEvent.click(submit());
  await screen.findByText('Must be at least 18 years old');
  const dob = screen.getByLabelText('Date of birth');
  expect(dob.getAttribute('aria-invalid')).toBe('true');
  expect(errorOf(dob)).toBe('Must be at least 18 years old');
  expect(errorOf(screen.getByLabelText('Email'))).toBe('');
  expect((screen.getByLabelText('First name') as HTMLInputElement).value).toBe('Olena');
  expect((screen.getByLabelText('Last name') as HTMLInputElement).value).toBe('Koval');
  expect((screen.getByLabelText('Email') as HTMLInputElement).value).toBe('olena@example.com');
  expect((dob as HTMLInputElement).value).toBe('2015-01-01');
});
