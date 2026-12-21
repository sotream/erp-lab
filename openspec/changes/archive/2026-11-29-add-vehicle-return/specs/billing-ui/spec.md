## ADDED Requirements

### Requirement: Final invoices in the list and detail

The invoice list SHALL show "Final" in the installment column for a final invoice. Its detail SHALL show "Final
invoice" instead of the installment, a "Return" section (return date, months of use, km per year, km allowance, km
driven, excess km, rate per km, excess mileage charge) and a table captioned "Damages" or "No damages recorded",
beside the usual amounts, payments, late fees and payment form. A final invoice of 0.00 SHALL say "Nothing to pay".

#### Scenario: Final invoice in the list

- **WHEN** the list contains the worked-example final invoice
- **THEN** its row shows "Final" as installment, due date 2027-08-29, amount 958.05 and status "Issued"

#### Scenario: Final invoice detail

- **WHEN** an accountant opens the worked-example final invoice
- **THEN** the detail shows "Final invoice", the Return section with 2027-08-15, 8, 15,000, 10,000, 11,250, 1,250,
  0.15 and 187.50, the Damages table with "Scratched rear bumper" 350.00 and "Cracked windscreen" 420.55, the
  amount 958.05 and the payment form prefilled with 958.05

#### Scenario: Nothing to pay

- **WHEN** a user opens a final invoice of 0.00
- **THEN** it shows "Paid", "No damages recorded" and "Nothing to pay", and no payment form

#### Scenario: Final invoice opened by its address

- **WHEN** a user opens `/billing/invoices/{id}` for a final invoice directly
- **THEN** the final invoice detail renders
