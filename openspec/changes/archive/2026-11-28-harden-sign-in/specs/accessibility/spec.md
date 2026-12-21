## ADDED Requirements

### Requirement: Screens and states of the login page
The audited set SHALL contain the themed login page, before and after a wrong password, with the same checks and
thresholds as the app screens in this capability (text contrast, non-text contrast, axe, focus not obscured, target
size, reflow and text spacing at 320 px). Both fields have visible labels; on error the message is an alert, both fields
are invalid and described by it, and focus is on the first invalid field.

#### Scenario: Login and wrong password
- **WHEN** the login page is shown, and again after a wrong password, at 1280 px and at 320 px
- **THEN** each state passes the audit, and after the wrong password the error has `role="alert"`, both fields have
  `aria-invalid` and `aria-describedby` pointing at it, and the username field has focus
