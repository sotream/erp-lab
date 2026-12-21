## ADDED Requirements

### Requirement: Buyout invoices in the list and detail

The list SHALL show "Buyout" in the installment column for a buyout invoice. Its detail SHALL show "Buyout invoice"
and a "Buyout" section (buyout date, residual value; installments voided and remaining principal when set; contract
end, days after it and late-use rent when set) and "Unpaid invoices of this contract stay payable.", beside the usual
amounts and actions. A buyout invoice of 0.00 SHALL say "Nothing to pay".

#### Scenario: Buyout invoice in the list

- **WHEN** the list contains the worked-example buyout invoice issued 2030-12-10
- **THEN** its row shows "Buyout" as installment, due date 2030-12-24, amount 7479.97 and status "Issued"

#### Scenario: Buyout invoice detail

- **WHEN** an accountant opens the worked-example buyout invoice
- **THEN** the detail shows "Buyout invoice", the Buyout section with 2030-12-10, 7200.00, "Installments voided" 1
  and "Remaining principal" 279.97, no km, damage or late-use rows, the amount 7479.97 and "Record payment"

#### Scenario: Buyout after the contract end

- **WHEN** an accountant opens the buyout invoice of a buyout on 2031-01-11
- **THEN** the Buyout section shows contract end 2031-01-01, 10 days and rent 105.56, and no voided rows
