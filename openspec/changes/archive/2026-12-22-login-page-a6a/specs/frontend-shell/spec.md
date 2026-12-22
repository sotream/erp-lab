## MODIFIED Requirements

### Requirement: Login page in the app's look
Keycloak's login pages SHALL use the `erp-lab` theme: the erp-lab mark and wordmark, a heading "Sign in", the title
"Sign in · erp-lab", the app's font, colours and background, all taken from `@erp/tokens`. The mark in the theme SHALL
be the same path as the shared `Logo`.

#### Scenario: Branded login
- **WHEN** the login page is shown
- **THEN** it shows the mark and the wordmark "erp-lab", the heading "Sign in" and the title "Sign in · erp-lab", the
  body renders in Inter and the page background is the app's paper colour
- **AND** no request the page makes answers 404

#### Scenario: Mark stays in sync
- **WHEN** the path in `Logo` differs from the path in the theme's `template.ftl`
- **THEN** the icons copies test fails naming that file
