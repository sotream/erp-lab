## ADDED Requirements

### Requirement: Swap invoices in the list and detail

The invoice list SHALL show "Swap" in the installment column for a swap invoice. Its detail SHALL show "Swap invoice"
instead of the installment, a "Swap" section with the swap's excess-mileage facts (excess km billed before only when
above 0) and a table captioned "Damages" or "No damages recorded", beside the usual amounts and actions. A final
invoice with excess km billed at swaps SHALL show them in its Return section.

#### Scenario: Swap invoice in the list

- **WHEN** the list contains the worked-example swap invoice
- **THEN** its row shows "Swap" as installment, due date 2027-05-24, amount 607.50 and status "Issued"

#### Scenario: Swap invoice detail

- **WHEN** an accountant opens the worked-example swap invoice
- **THEN** the detail shows "Swap invoice", the Swap section with 2027-05-10, 5, 15,000, 6,250, 7,500, 1,250, 0.15
  and 187.50 and no "excess km billed before" row, the Damages table with "Dented door" 420.00 and the amount 607.50

#### Scenario: Final invoice after a billed swap

- **WHEN** a user opens a final invoice with `kmExcessBilled` 1250
- **THEN** its Return section shows "Excess km billed at swaps" 1,250
