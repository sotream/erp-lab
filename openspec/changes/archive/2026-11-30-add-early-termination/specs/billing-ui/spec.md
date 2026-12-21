## ADDED Requirements

### Requirement: Early-termination rows on a final invoice

The Return section of a final invoice with an early-termination part SHALL also show "Installments voided",
"Remaining principal" and "Early termination penalty (3 %)"; the labels are fixed text, the rate in the last one
is not read from `penaltyRate`. Without the part these rows SHALL be absent.

#### Scenario: Early termination in the detail

- **WHEN** a user opens the worked-example final invoice (returned 2027-08-15)
- **THEN** the Return section also shows "Installments voided" 41, "Remaining principal" 10420.98 and "Early
  termination penalty (3 %)" 312.63, and the amount is 11691.66

#### Scenario: Final invoice without early termination

- **WHEN** a user opens the final invoice of the worked-example contract returned on 2031-01-11, or a final invoice
  of 0.00
- **THEN** the Return section has none of the three early-termination rows

## MODIFIED Requirements

### Requirement: Final invoices in the list and detail

The invoice list SHALL show "Final" in the installment column for a final invoice. Its detail SHALL show "Final
invoice" instead of the installment, a "Return" section (return date, months of use, km per year, km allowance, km
driven, excess km, rate per km, excess mileage charge) and a table captioned "Damages" or "No damages recorded",
beside the usual amounts, payments, late fees and payment form. A final invoice of 0.00 SHALL say "Nothing to pay".

#### Scenario: Final invoice in the list

- **WHEN** the list contains the worked-example final invoice
- **THEN** its row shows "Final" as installment, due date 2027-08-29, amount 11691.66 and status "Issued"

#### Scenario: Final invoice detail

- **WHEN** an accountant opens the worked-example final invoice
- **THEN** the detail shows "Final invoice", the Return section with 2027-08-15, 8, 15,000, 10,000, 11,250, 1,250,
  0.15 and 187.50, the Damages table with "Scratched rear bumper" 350.00 and "Cracked windscreen" 420.55, the
  amount 11691.66 and the payment form prefilled with 11691.66

#### Scenario: Nothing to pay

- **WHEN** a user opens a final invoice of 0.00
- **THEN** it shows "Paid", "No damages recorded" and "Nothing to pay", and no payment form

#### Scenario: Final invoice opened by its address

- **WHEN** a user opens `/billing/invoices/{id}` for a final invoice directly
- **THEN** the final invoice detail renders
