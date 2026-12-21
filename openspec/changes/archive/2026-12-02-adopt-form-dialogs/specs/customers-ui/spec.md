## MODIFIED Requirements

### Requirement: Review queue and decision

`/customers/applications` SHALL list applications with a status filter; for a credit officer it SHALL open filtered
to "In review". The application detail SHALL show the customer, the vehicle snapshot, the amounts, the payment
estimate, score, status, reasons and any decision. For an application in review, a `credit-officer` sees "Decide",
which opens a dialog "Decide application" with "Reason", "Cancel", "Reject" and "Approve"; both decisions need a
reason.

#### Scenario: Credit officer approves

- **WHEN** user `credit` presses "Decide" on an application in review, enters a reason and presses "Approve"
- **THEN** the dialog closes, focus is on the heading, and the detail shows "Approved", the reason, `credit` and the
  time

#### Scenario: Credit officer rejects

- **WHEN** user `credit` presses "Decide", enters a reason and presses "Reject"
- **THEN** the dialog closes and the detail shows "Rejected" and the reason

#### Scenario: Reason missing

- **WHEN** user `credit` presses "Approve" or "Reject" in the dialog with an empty or blank reason
- **THEN** no request is sent, the dialog stays open, and "Reason" is marked invalid with "Enter a reason" and focused

#### Scenario: Others cannot decide

- **WHEN** user `sales` opens an application in review
- **THEN** there is no "Decide" and no approve or reject action

#### Scenario: Unknown application

- **WHEN** a user opens an application id that does not exist
- **THEN** the heading is "Application not found" and a link leads back to the applications

#### Scenario: Decided meanwhile

- **WHEN** the decision gets 409
- **THEN** the application reloads; if it is still in review the dialog stays open with the reason and says it was
  changed by someone else, otherwise the dialog closes and the page says it was changed by someone else
