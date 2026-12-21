## ADDED Requirements

### Requirement: Buy out from the detail

For `sales` and `admin` a `SIGNED` contract SHALL offer "Buy out vehicle" from its window start (Berlin date) and
before it say "A buyout is possible from {date}.". It SHALL open a dialog "Buy out vehicle" (ADR 0019) with
no fields that states the vehicle, the residual value and what Billing adds ("Keep lease", "Confirm"). A 409 reloads the contract and follows ADR 0019: the dialog stays with the message while the buyout is still offered,
else it closes and the message goes to the page alert.

#### Scenario: Window not open yet

- **WHEN** user `sales` opens the worked-example contract on 2030-11-30 (Berlin)
- **THEN** the detail says "A buyout is possible from 2030-12-01." and there is no "Buy out vehicle"

#### Scenario: Buy out

- **WHEN** user `sales` opens the worked-example contract on 2030-12-10 and presses "Buy out vehicle"
- **THEN** the dialog shows the make, model and VIN, "Residual value 7200.00" and "Billing adds the principal of
  installments not yet issued and, after the contract end, rent per day. Unpaid invoices stay payable. The vehicle is
  sold and the contract closes. This cannot be undone."

#### Scenario: Confirm the buyout

- **WHEN** user `sales` then presses "Confirm"
- **THEN** the dialog closes, focus is on the heading, the detail shows "Buying out" and "Buyout requested on
  2030-12-10. Waiting for Fleet and Billing.", and after the poll sees `CLOSED` the status region says "Contract bought
  out"

#### Scenario: Keep the lease

- **WHEN** user `sales` opens the dialog and presses "Keep lease" or Escape
- **THEN** the dialog closes and nothing is sent

#### Scenario: Conflict while still offered

- **WHEN** the buyout answers 409 for a stale version and the reloaded contract is still `SIGNED` in its window
- **THEN** the dialog stays open and its alert shows the conflict

#### Scenario: Conflict after the action is gone

- **WHEN** the buyout answers 409 and the reloaded contract is no longer `SIGNED`
- **THEN** the dialog closes and the page alert says the contract was changed

#### Scenario: Readers do not buy out

- **WHEN** users `accountant` and `credit` open a `SIGNED` contract in the window
- **THEN** there is no "Buy out vehicle"

### Requirement: Follow a buyout on the detail

While `BUYING_OUT` the detail SHALL show "Buyout requested on {date}. Waiting for Fleet and Billing.", offer no
action, and poll every second for 30 s, then offer "Refresh". Polling SHALL stop as soon as the status is not
`BUYING_OUT`: `CLOSED` → status "Contract bought out"; `SIGNED` → alert "The buyout did not go through. Check the vehicle and try
again."; `RETURNING` → alert "The buyout did not go through: the vehicle was returned." and the returning
view.

#### Scenario: Rejected buyout

- **WHEN** the poll sees the `BUYING_OUT` contract become `SIGNED` again
- **THEN** polling stops, the alert says "The buyout did not go through. Check the vehicle and try again." and "Buy
  out vehicle" is offered again

#### Scenario: Returned during the buyout

- **WHEN** the poll sees the `BUYING_OUT` contract become `RETURNING`
- **THEN** polling stops, the alert says "The buyout did not go through: the vehicle was returned." and the detail
  shows "Return registered on {date}. Waiting for the final invoice."

#### Scenario: Poll runs out

- **WHEN** the contract is still `BUYING_OUT` after 30 s
- **THEN** polling stops and "Refresh" is offered

## MODIFIED Requirements

### Requirement: Contract list and detail

`/contracts` SHALL list contracts newest first with customer, vehicle, monthly payment, status and a status filter
(Draft, Signing, Signed, Buying out, Returning, Closed,
Cancelled). `/contracts/{id}` SHALL show the terms, snapshot, totals and
schedule. For `sales` a draft offers "Cancel draft" and a signing or not-yet-started signed one "Cancel contract";
each opens a dialog of that title with "Reason", "Keep contract" and "Confirm".

#### Scenario: Schedule on the detail

- **WHEN** a user opens a 48-month contract
- **THEN** the schedule shows 48 rows with due date, payment, interest, principal and balance

#### Scenario: Cancel a draft

- **WHEN** user `sales` presses "Cancel draft", enters a reason and presses "Confirm"
- **THEN** the dialog closes, focus is on the heading, the status region says "Contract cancelled", and the detail
  shows "Cancelled", the reason and who cancelled

#### Scenario: Cancel while signing

- **WHEN** user `sales` opens a `SIGNING` contract and cancels it with a reason in the "Cancel contract" dialog
- **THEN** the detail shows "Cancelled" and stops checking the contract

#### Scenario: Cancel a signed contract

- **WHEN** user `sales` opens a `SIGNED` contract whose start date is in the future
- **THEN** it offers "Cancel contract", and after a cancel with a reason in its dialog it shows "Cancelled"

#### Scenario: Reason missing

- **WHEN** user `sales` presses "Confirm" in the "Cancel draft" dialog with an empty or blank reason
- **THEN** no request is sent, the dialog stays open, and "Reason" is marked invalid with "Enter a reason" and focused

#### Scenario: Enter does not cancel

- **WHEN** user `sales` types a reason in the "Cancel draft" dialog and presses Enter in "Reason"
- **THEN** no request is sent and the dialog stays open; only "Confirm" cancels

#### Scenario: Keep the contract

- **WHEN** user `sales` types a reason in the "Cancel draft" dialog and presses "Keep contract" or Escape
- **THEN** nothing is sent, the dialog closes, the draft is unchanged and focus is on "Cancel draft"

#### Scenario: Changed meanwhile

- **WHEN** the service answers 409 to a cancel
- **THEN** the contract reloads; if it still offers a cancel the dialog stays open with the reason and says the
  contract changed, otherwise the dialog closes and the detail says it changed

#### Scenario: Others cannot cancel

- **WHEN** user `credit` opens a draft
- **THEN** there is no "Cancel draft" action

#### Scenario: Filter by the new statuses

- **WHEN** the user picks "Closed" in the status filter
- **THEN** the list asks for `status=CLOSED` and shows the status label "Closed" on each row

#### Scenario: Empty and error

- **WHEN** there are no contracts, or the service fails
- **THEN** the list shows "No contracts yet", or an error with a retry action

#### Scenario: Unknown contract

- **WHEN** a user opens a contract id that does not exist
- **THEN** the heading is "Contract not found", the title is "Contract not found · Contracts · erp-lab", and a link
  leads back to the list

### Requirement: Returning and closed contracts

The contract detail SHALL show a `RETURNING` contract as "Returning" with "Return registered on {date}. Waiting for
the final invoice." and a `CLOSED` contract as "Closed" with its closing date and a plain link "Final invoice" to
`/billing/invoices/{finalInvoiceId}`; a contract closed by a buyout says "Bought out on {buyout date}" instead and the
link is named "Buyout invoice". Neither offers a cancel or buyout action. Dates are shown in Europe/Berlin.

#### Scenario: Returning contract

- **WHEN** a user opens a `RETURNING` contract with `returnedAt` 2027-08-14T22:30:00Z
- **THEN** the detail shows "Returning" and "Return registered on 2027-08-15. Waiting for the final invoice." and no
  "Cancel contract"

#### Scenario: Closed contract

- **WHEN** a user opens a `CLOSED` contract
- **THEN** the detail shows "Closed", the closing date and a link "Final invoice" to the invoice in Billing, with no
  cancel action, and the schedule is still shown

#### Scenario: Bought-out contract

- **WHEN** a user opens a `CLOSED` contract with a `buyout` block dated 2030-12-10
- **THEN** the detail shows "Closed", "Bought out on 2030-12-10" and a link "Buyout invoice" to the invoice in Billing,
  and no "Final invoice" link, cancel or buyout action
