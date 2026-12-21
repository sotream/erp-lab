## ADDED Requirements

### Requirement: Full stack runs the vehicle return

`scripts/infra.sh up --app` SHALL give the billing service the fleet service's address inside the network, so the
return saga runs end to end in containers: Fleet records the return, contract-service orchestrates, Billing reads the
contract and the return with its service token and replies on `billing.billing-events`.

#### Scenario: Return through the shell

- **WHEN** the full-stack test signs a contract that starts today (Berlin), and `fleet` records a return through the
  shell with an odometer above the handover mileage and one damage
- **THEN** within 60 seconds the contract is `CLOSED` with a `finalInvoiceId`, the vehicle is `IN_STOCK` with the new
  mileage and no holder, the return is `COMPLETED`, and `accountant` reads a `FINAL` invoice for the contract whose
  amount is the damage plus the excess charge

#### Scenario: Return before the start through the shell

- **WHEN** the full-stack test signs a contract that starts tomorrow and `fleet` records a return
- **THEN** the answer is 409 and the vehicle stays `LEASED`

#### Scenario: Return roles through the shell

- **WHEN** `sales` records a return and `fleet` lists invoices through the shell
- **THEN** both answers are 403

#### Scenario: Browser flow

- **WHEN** in the browser `fleet` records a return on the vehicle detail and then `accountant` opens the contract's
  invoices
- **THEN** the vehicle detail announces "Vehicle back in stock" and the accountant sees a "Final" invoice

#### Scenario: From the closed contract to its final invoice

- **WHEN** in the browser `accountant` opens the closed contract in Contracts and follows its "Final invoice" link
- **THEN** the Billing remote shows that final invoice
