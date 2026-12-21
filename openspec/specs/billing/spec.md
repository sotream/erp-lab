# billing Specification

## Purpose

Turns the payment schedule of a signed contract into invoices, issues them and marks them overdue on time, records
the customer's payments and lets users find invoices, with the same role and privacy rules as the other modules.

## Requirements

### Requirement: Invoices from a signed contract

When billing receives `ContractSigned`, it SHALL read the contract and, if it is `SIGNED`, `RETURNING` or `CLOSED`,
store one `SCHEDULED` invoice per schedule row: kind `INSTALLMENT`, installment = row number of the total rows,
amount = row payment, due date = row due date, issue date = due date minus 14 days, plus contract id, customer id and
display name. Any other status gets none. Down payment and residual value are not invoiced.

#### Scenario: Signed contract becomes invoices

- **WHEN** `ContractSigned` arrives for the worked-example contract (48 rows, start 2027-01-01, monthly payment 316.67)
- **THEN** 48 `SCHEDULED` invoices exist for it; installment 1 of 48 has amount 316.67, due date 2027-02-01 and issue
  date 2027-01-18; installment 48 has amount 316.75 and due date 2031-01-01; late fees and paid are 0.00

#### Scenario: Down payment and residual value are not invoiced

- **WHEN** the worked-example contract (down payment 4800.00, residual value 7200.00) gets its invoices
- **THEN** the invoice amounts add up to 15200.24, the contract's total of payments, and no invoice carries the down
  payment or the residual value

#### Scenario: Issue date across a month boundary

- **WHEN** a schedule row is due 2027-03-10, and another is due 2028-02-29
- **THEN** their issue dates are 2027-02-24 and 2028-02-15

#### Scenario: Contract starting on a month end

- **WHEN** a contract starting 2027-01-31 is signed
- **THEN** installment 1 is due 2027-02-28 and has the issue date 2027-02-14

#### Scenario: Contract cancelled before the schedule was read

- **WHEN** `ContractSigned` arrives but the contract service already reports the contract as `CANCELLED`
- **THEN** no invoices exist for it

#### Scenario: Billing lagged behind a return

- **WHEN** `ContractSigned` and then `ContractReturned` for the same contract are handled only after the contract is
  already `CLOSED`, returned on 2027-08-15
- **THEN** the installments are created from the schedule, then those due after 2027-08-15 that are still
  `SCHEDULED` become `VOID`, and the final invoice exists

### Requirement: Schedule read with a service token

Billing SHALL read the contract with its own service token (client credentials), never a user's token. A read that
fails for any reason other than the known "contract not found" answer SHALL be retried until it succeeds: no
connection, timeout, 5xx, 401, 403, 429, other 4xx, any other 404, and 3xx (redirects are not followed). Every event
on the same partition waits meanwhile, not only that contract's.

#### Scenario: Service token on the read

- **WHEN** billing reads a contract after `ContractSigned`
- **THEN** the contract service receives a bearer token issued to the billing client that carries the role
  `billing-service`

#### Scenario: Contract service unavailable, then back

- **WHEN** the contract service answers 503 to the first two reads and 200 to the third
- **THEN** the invoices are created once, after the third read

#### Scenario: Other contracts on the partition wait

- **WHEN** the read for contract A keeps failing and a `ContractSigned` for contract B arrives on the same partition
- **THEN** B gets no invoices until A's read succeeds, and then both get theirs, A first

#### Scenario: Cancel waits behind a failing read

- **WHEN** the contract service is down while `ContractSigned` and then `ContractCancelled` for the same contract
  arrive, and it comes back reporting the contract `SIGNED`
- **THEN** the invoices are created and then the cancel is applied, so all of them end `VOID`

#### Scenario: Stale token, then a new one

- **WHEN** the contract service answers 401 to a read made with a cached token
- **THEN** billing drops that token, gets a new one from the token endpoint for the retry, and the read with the new
  token gets 200 and creates the invoices

#### Scenario: Role missing, then granted

- **WHEN** the contract service answers 403 to several reads and 200 once the role is granted
- **THEN** the event is retried until the 200 and its invoices are created once

#### Scenario: Rejected credentials are reported, not flooded

- **WHEN** reads keep getting 401 or 403 for three minutes
- **THEN** the log has at most one ERROR line per minute saying "billing-service role or secret rejected", with no
  payload and no token

#### Scenario: Other client errors and redirects

- **WHEN** the contract service answers 400, 429 or a 302 to a read, and later 200
- **THEN** each failed read is retried, the redirect is not followed, and the invoices are created once after the 200

#### Scenario: Unknown contract

- **WHEN** the contract service answers 404 with its problem+json "Contract not found" for the contract of a
  `ContractSigned`, and a valid event follows
- **THEN** no invoices exist for the unknown contract, the event is not retried, and the next event is handled

#### Scenario: 404 from a wrong URL

- **WHEN** a read gets a 404 that is not the contract service's "Contract not found" answer, for example because
  `CONTRACT_SERVICE_URL` points to another service
- **THEN** billing logs an ERROR and retries the event; nothing is skipped

### Requirement: The contract read is checked

Billing SHALL check a 200 answer before it stores anything: a known status (`DRAFT`, `SIGNING`, `SIGNED`,
`BUYING_OUT`, `RETURNING`, `CLOSED` or `CANCELLED`), a customer id, a customer name of 1 to 250 characters, and 1 to 120 schedule
rows numbered 1 to n in due-date order, each with a due date and a payment above 0 as a plain decimal string
(digits, optionally a point and 1 or 2 decimals). A failed check SHALL skip the event like a malformed one, without
retry.

#### Scenario: 200 with an empty schedule

- **WHEN** the contract service answers 200 for a `SIGNED` contract with an empty schedule
- **THEN** no invoices exist for it, the event is not retried, and the next event is handled

#### Scenario: 200 with bad rows

- **WHEN** the answer has a row with payment 0.00, a row with payment "1E+2", a row with payment
  "100.000", a row without a due date, a missing
  status, or a customer name of 300 characters
- **THEN** no invoices exist for that contract and the event is skipped

#### Scenario: Signed contract read while buying out

- **WHEN** Billing handles a late `ContractSigned` and the contract read answers status `BUYING_OUT`
- **THEN** the answer passes the check and the installments are stored as for a `SIGNED` contract

#### Scenario: What a skip logs

- **WHEN** an event is skipped after a 404 or a failed check
- **THEN** the log line has the topic, partition, offset and contract id, and no `eventId`, no raw JSON, no customer id
  or name and no amount

### Requirement: Duplicate and malformed contract events

Each contract event SHALL be applied at most once by its `eventId`. A contract SHALL get its installments and its
final invoice at most once, and each swap at most one swap invoice, whatever the `eventId`. Malformed events SHALL be
skipped without retry and logged with topic, partition and offset only: bad JSON, an unknown `type`, a missing or
non-UUID `eventId` or `contractId`, `ContractReturned` without a UUID `returnId`, `ContractVehicleSwapped` without a
UUID `swapId`.

#### Scenario: Same event twice

- **WHEN** the same `ContractSigned` event is delivered twice
- **THEN** the contract has one set of invoices and the contract service was read once

#### Scenario: Second signed event for the same contract

- **WHEN** a second `ContractSigned` with a new `eventId` arrives for a contract that already has invoices
- **THEN** no further invoices are created and the existing ones are unchanged

#### Scenario: Malformed event

- **WHEN** events with an unknown `type`, with a non-UUID `contractId`, a `ContractReturned` without `returnId` and a
  `ContractVehicleSwapped` without `swapId` arrive, followed by a valid `ContractSigned`
- **THEN** all four are skipped, the captured log does not contain their payload text, and the valid event creates
  its invoices

### Requirement: A cancelled contract voids its unissued invoices

When billing receives `ContractCancelled`, every `SCHEDULED` invoice of that contract SHALL become `VOID`. Issued,
overdue and paid invoices SHALL stay unchanged. A `VOID` invoice is never issued, never overdue and takes no payment.

#### Scenario: Cancel before the start

- **WHEN** `ContractCancelled` arrives for a contract whose 48 invoices are all `SCHEDULED`
- **THEN** all 48 are `VOID`, and a later job run issues none of them

#### Scenario: Cancel after an invoice was issued

- **WHEN** `ContractCancelled` arrives for a contract whose installment 1 is `ISSUED`
- **THEN** installment 1 stays `ISSUED` and the remaining `SCHEDULED` installments are `VOID`

#### Scenario: Cancel for an unknown contract or twice

- **WHEN** `ContractCancelled` arrives for a contract without invoices, and another `ContractCancelled` with a new
  `eventId` arrives for an already cancelled contract
- **THEN** nothing changes in either case

#### Scenario: Cancel commits while the job issues the same invoice

- **WHEN** the cancel commits while the job is between reading and writing installment 1, and in a second case the job
  commits the issue first and the cancel arrives afterwards
- **THEN** in the first case installment 1 is `VOID` and was never issued; in the second it stays `ISSUED` and the
  other installments are `VOID`

### Requirement: The daily job issues invoices

A job SHALL run every day at 00:05 Europe/Berlin and once when the service starts. Its business date is today in
Europe/Berlin from the injected clock. Each `SCHEDULED` invoice whose issue date is on or before the business date
SHALL become `ISSUED`, recording the business date as `issuedOn`. Missed days are caught up by the next run.

#### Scenario: Issue on the issue date

- **WHEN** the job runs with the business date 2027-01-18
- **THEN** installment 1 (issue date 2027-01-18) is `ISSUED` with `issuedOn` 2027-01-18 and installment 2 (issue date
  2027-02-15) stays `SCHEDULED`

#### Scenario: Day before the issue date

- **WHEN** the job runs with the business date 2027-01-17
- **THEN** installment 1 stays `SCHEDULED`

#### Scenario: Business date in Berlin, not UTC

- **WHEN** the clock says 2027-01-17T23:30:00Z (00:30 on 2027-01-18 in Berlin)
- **THEN** the business date is 2027-01-18 and installment 1 is issued

#### Scenario: Catch up after missed days

- **WHEN** the job did not run between 2027-01-10 and 2027-02-20, then runs with the business date 2027-02-20
- **THEN** installments 1 and 2 have `issuedOn` 2027-02-20; installment 2 is `ISSUED` and installment 1, due 2027-02-01, is `OVERDUE` in the same run (see "Issued and overdue in one run")

### Requirement: Unpaid invoices become overdue

The job SHALL mark an `ISSUED` invoice with an outstanding amount `OVERDUE` when the business date is after its due
date, and charge late fees as defined in `late-fees`. An invoice paid in full on or before its due date never becomes
overdue. Outstanding = amount + late fees - waived fees - paid, where waived fees are 0.00 until a waiver as defined
in `fee-waiver`.

#### Scenario: Overdue the day after the due date

- **WHEN** installment 1 (due 2027-02-01, nothing paid) is `ISSUED` and the job runs with the business date 2027-02-01,
  then with 2027-02-02
- **THEN** it is still `ISSUED` after the first run and `OVERDUE` after the second

#### Scenario: Month end

- **WHEN** an unpaid invoice is due 2027-02-28 and the job runs with the business date 2027-03-01
- **THEN** it is `OVERDUE`

#### Scenario: Paid on the due date

- **WHEN** installment 1 is paid in full with `paidOn` 2027-02-01 and the job runs with the business date 2027-02-02
- **THEN** it is `PAID` and has no late fees

#### Scenario: Partly paid by the due date

- **WHEN** 100.00 of installment 1 was paid by 2027-02-01 and the job runs with the business date 2027-02-02
- **THEN** it is `OVERDUE`

#### Scenario: Issued and overdue in one run

- **WHEN** a late `ContractSigned` stores installment 1 (issue date 2027-01-18, due 2027-02-01) on 2027-02-05 and the
  job runs with the business date 2027-02-05
- **THEN** the one run makes it `ISSUED` with `issuedOn` 2027-02-05, then `OVERDUE`, with the `ONE_OFF` line dated
  2027-02-02 and `DAILY` lines for 2027-02-02 to 2027-02-04, late fees 10.48

#### Scenario: Outstanding after a waiver

- **WHEN** an overdue invoice of 316.67 with late fees 10.32 and 100.00 paid has its fees waived
- **THEN** its outstanding amount is 216.67 (316.67 + 10.32 - 10.32 - 100.00)

### Requirement: The job can run twice

Running the job again for the same business date, or for an earlier one, SHALL change nothing: no second issue, no
second overdue mark, no duplicate or extra fee. Each invoice SHALL be handled in its own transaction, so a failure on
one does not stop the others. An invoice changed concurrently SHALL be handled again on fresh state.

#### Scenario: Same day twice

- **WHEN** the job runs twice with the business date 2027-02-03
- **THEN** the second run changes no invoice, no version and no fee

#### Scenario: Clock moved back

- **WHEN** the job runs with the business date 2027-02-05 and then with 2027-02-03
- **THEN** the second run changes nothing

#### Scenario: Payment commits while the job works

- **WHEN** a payment on overdue installment 1 commits while the job is between reading and writing that invoice
- **THEN** the payment is stored once, the job handles the invoice again on the new state, and its fee lines are
  added once

#### Scenario: Job commits before a payment

- **WHEN** the job adds a fee line to installment 1 and then a payment arrives with the version read before the run
- **THEN** the payment answer is 409 and no payment is stored

### Requirement: Record a payment

An `accountant` or `admin` SHALL record a payment on `POST /api/billing/invoices/{id}/payments` with `amount`, `paidOn`
and the invoice's current `version`, on an `ISSUED` or `OVERDUE` invoice. The answer is 201 with the updated invoice.
Partial payments are allowed. When the outstanding amount reaches 0.00 the invoice SHALL become `PAID`.

#### Scenario: Partial payment

- **WHEN** user `accountant` records 100.00 paid on 2027-01-25 on `ISSUED` installment 1 (316.67)
- **THEN** the response is 201, the invoice is still `ISSUED` with paid 100.00 and outstanding 216.67, the payment shows
  amount, date, `recordedBy` `accountant` and `recordedAt`, and the version grew by one

#### Scenario: Payment that settles the invoice

- **WHEN** the remaining 216.67 is recorded on that invoice
- **THEN** it is `PAID` with outstanding 0.00

#### Scenario: Settle an overdue invoice with its fees

- **WHEN** an `OVERDUE` invoice of 316.67 has late fees 10.32 and 326.99 is recorded
- **THEN** it is `PAID` and no further fee is charged by later job runs

#### Scenario: Pay the amount but not the fees

- **WHEN** an `OVERDUE` invoice of 316.67 with late fees 10.32 receives 316.67
- **THEN** it stays `OVERDUE` with outstanding 10.32

#### Scenario: Amount as a string or a number

- **WHEN** one payment sends `"amount": "100.00"` and another `"amount": 100.00`
- **THEN** both answers are 201 and both payments are 100.00

#### Scenario: Admin records a payment

- **WHEN** user `admin` records a payment on an issued invoice
- **THEN** the response is 201 and `recordedBy` is `admin`

### Requirement: Payment checks run in a fixed order

Checks SHALL run in this order: 401; 403 (role, or a token without `preferred_username`); 422 on the fields (amount
missing, 0 or less, over 2 decimals or 10 integer digits; `paidOn` missing or after today in Europe/Berlin; `version`
missing; unknown fields); 404; 409 (stale version, or `SCHEDULED`, `PAID`, `VOID`); 422 for `paidOn` before the issue
date or amount above outstanding.

#### Scenario: Overpayment

- **WHEN** 316.68 is recorded on an invoice with outstanding 316.67
- **THEN** the response is 422 with an error on `amount`, and the invoice and its payments are unchanged

#### Scenario: Exactly the outstanding amount

- **WHEN** 316.67 is recorded on an invoice with outstanding 316.67
- **THEN** the response is 201 and the invoice is `PAID`

#### Scenario: Invalid fields

- **WHEN** payments are recorded with amount 0, with amount -5.00, with amount 10.005, without `paidOn`, with
  `paidOn` tomorrow, and without `version`
- **THEN** each answer is 422 problem+json naming the field

#### Scenario: Today is a Berlin date

- **WHEN** the clock says 2027-01-17T23:30:00Z and payments on issued installment 1 have `paidOn` 2027-01-18 and
  2027-01-19
- **THEN** the first is 201 and the second is 422 on `paidOn`

#### Scenario: Payment date before the issue date

- **WHEN** a payment on installment 1 (issue date 2027-01-18) has `paidOn` 2027-01-17
- **THEN** the response is 422 with an error on `paidOn`

#### Scenario: Token without a username

- **WHEN** a token with the role `accountant` but no `preferred_username` records a payment with an invalid body
- **THEN** the response is 403

#### Scenario: Unknown invoice

- **WHEN** a payment names an invoice id that does not exist
- **THEN** the response is 404

#### Scenario: Stale version

- **WHEN** a payment carries a version other than the stored one, for example a form opened yesterday before the
  night's job charged a fee
- **THEN** the response is 409 and nothing changes

#### Scenario: Two payments at once

- **WHEN** two payments with the same current version are sent at the same time
- **THEN** one is 201 and the other is 409, and exactly one payment is stored

#### Scenario: Invoice that takes no payment

- **WHEN** a payment is recorded on a `SCHEDULED`, a `PAID` and a `VOID` invoice
- **THEN** each answer is 409

#### Scenario: Validation before existence

- **WHEN** a payment with amount 0 names an unknown invoice id
- **THEN** the response is 422

### Requirement: Find invoices

The service SHALL return one invoice with its payments and late fees on `GET /api/billing/invoices/{id}` (404 when
unknown) and a page on `GET /api/billing/invoices`, by due date then id, filtered optionally by `status`, `contractId`
and `customerId`, with `page` (from 0) and `size` (1 to 100, default 20). Bad paging, an unknown status or a non-UUID
SHALL give 400. Amounts are strings with two decimals. Every invoice SHALL show its `kind`, `INSTALLMENT`, `FINAL`,
`SWAP` or `BUYOUT`.

#### Scenario: Invoices of a contract

- **WHEN** a user lists invoices with a contract's id
- **THEN** only that contract's invoices are returned, installment 1 first, with `total` 48

#### Scenario: Filter by status

- **WHEN** a user lists invoices with `status=OVERDUE`
- **THEN** only overdue invoices are returned

#### Scenario: Paging out of range

- **WHEN** a user lists invoices with `size=101`, `page=-1`, `status=LATE` or `contractId=abc`
- **THEN** each response is 400 problem+json

#### Scenario: Detail with payments and fees

- **WHEN** a user reads an overdue invoice that has one payment and three fee lines
- **THEN** the response has amount, late fees, paid, outstanding, status, version, the payment and the three fee lines
  with their dates, kinds and amounts

#### Scenario: Final invoice detail

- **WHEN** a user reads the worked-example final invoice
- **THEN** the response has kind `FINAL`, no installment numbers, amount "11691.66", and `final` with `returnId`,
  `returnDate` 2027-08-15, `monthsOfUse` 8, `kmPerYear` 15000, `kmAllowance` 10000, `kmDriven` 11250, `kmExcess`
  1250, `ratePerKm` "0.15", `excessCharge` "187.50", the two `damages` lines, `damagesTotal` "770.55" and
  `earlyTermination` with `installmentsVoided` 41, `remainingPrincipal` "10420.98", `penaltyRate` "0.03" and
  `penalty` "312.63"

#### Scenario: Swap invoice detail

- **WHEN** a user reads the worked-example swap invoice
- **THEN** the response has kind `SWAP`, no installment numbers, amount "607.50", and `swap` with `swapId`,
  `swapDate` 2027-05-10, `monthsOfUse` 5, `kmPerYear` 15000, `kmAllowance` 6250, `kmDriven` 7500, `kmExcessBilled` 0,
  `kmExcess` 1250, `ratePerKm` "0.15", `excessCharge` "187.50", the `damages` line "Dented door" "420.00" and
  `damagesTotal` "420.00"

#### Scenario: Buyout invoice detail

- **WHEN** a user reads the worked-example buyout invoice (bought out 2030-12-10)
- **THEN** the response has kind `BUYOUT`, no installment numbers, no `final` and no `swap`, amount "7479.97", and
  `buyout` with `buyoutDate` 2030-12-10, `residualValue` "7200.00", `installmentsVoided` 1 and `remainingPrincipal`
  "279.97", and no late-use rows

#### Scenario: Buyout invoice after the contract end

- **WHEN** a user reads the buyout invoice of the worked-example contract bought out on 2031-01-11
- **THEN** `buyout` has `residualValue` "7200.00", no voided installments, and `contractEnd` 2031-01-01, `daysLate`
  10, `monthlyPayment` "316.67" and `lateUseCharge` "105.56"; the amount is "7305.56"

#### Scenario: Final invoice in the contract's list

- **WHEN** a user lists the invoices of a returned contract
- **THEN** the final invoice is in the list with kind `FINAL`, ordered by its due date like the others

#### Scenario: Swap invoice in the contract's list

- **WHEN** a user lists the invoices of a contract with a swap invoice
- **THEN** the swap invoice is in the list with kind `SWAP`, ordered by its due date like the others

#### Scenario: Unknown invoice

- **WHEN** a user reads an invoice id that does not exist
- **THEN** the response is 404 problem+json

### Requirement: Billing access by role

Reading invoices SHALL need `sales`, `credit-officer`, `accountant` or `admin`; recording a payment SHALL need
`accountant` or `admin`. Others get 403, missing or invalid tokens 401, before any other check. Error bodies and logs
SHALL NOT contain customer names or amounts.

#### Scenario: Sales reads but cannot record a payment

- **WHEN** user `sales` lists invoices and then records a payment
- **THEN** the list is 200 and the payment is 403

#### Scenario: Credit officer reads

- **WHEN** user `credit` reads an invoice
- **THEN** the response is 200

#### Scenario: Fleet manager has no access

- **WHEN** user `fleet` lists invoices
- **THEN** the response is 403

#### Scenario: Service role is not a user role

- **WHEN** a token that carries only `billing-service` lists invoices
- **THEN** the response is 403

#### Scenario: No token

- **WHEN** a payment or a list request has no token or an invalid one
- **THEN** the response is 401, also when the body is invalid

#### Scenario: No names or amounts in errors

- **WHEN** a payment is rejected with 409 or 422
- **THEN** the problem body contains neither the customer name nor any amount
