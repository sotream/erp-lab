# Customers and credit

Customers keeps the register of people and companies that lease cars, takes lease applications and scores them. It is a Spring service (`services/customer-service`, package `lab.erp.customer`, database `customer`, port 8082). The remote is `frontend/remotes/customers`.

The service owns customers and applications. It reads vehicles from Fleet but never changes them, and it has no events yet. Reserving the car is the job of the contract saga.

## Permissions

Every endpoint needs a signed-in user. Reading customers and applications needs `sales`, `credit-officer`, `accountant` or `admin`. Registering a customer and submitting an application need `sales` or `admin`. Deciding a review needs `credit-officer` or `admin`. Other roles get 403, a missing token 401, both before any validation. See [security](../security.md).

## API

All paths go through the gateway. Errors are `application/problem+json` with `errors: [{field, message}]` for field problems. Messages name fields and never carry submitted or stored values.

| Method and path                         | Purpose                                                          | Roles                  |
|-----------------------------------------|------------------------------------------------------------------|------------------------|
| `POST /api/customers`                   | Register a person or a company. 201, 409 for a duplicate email or registration number. | sales, admin |
| `GET /api/customers/{id}`               | One customer.                                                    | readers                |
| `GET /api/customers`                    | Page, `q` searches names, email and registration number.         | readers                |
| `POST /api/applications`                | Submit and score an application. 201.                            | sales, admin           |
| `GET /api/applications/{id}`            | One application.                                                 | readers                |
| `GET /api/applications`                 | Page, newest first, filters `status` and `customerId`. A bad filter gets 400. | readers   |
| `POST /api/applications/{id}/decision`  | Decide an `IN_REVIEW` application with `decision`, `reason`, `version`. | credit-officer, admin |

Pages are `{items, page, size, total}`, `size` 1 to 100. Amounts are EUR, sent as numbers or strings with up to two decimals and returned as strings with two decimals.

An application carries `customerId`, `vehicleId`, `termMonths` (12 to 60), `downPayment` (0 or more), `monthlyIncome` (above 0; a company's monthly revenue) and `monthlyObligations` (0 or more). The response adds the vehicle snapshot (`vin`, `make`, `model`, `listPrice`), `paymentEstimate`, `burden`, `score`, `status`, `reasons`, `version`, `submittedAt` and, once decided by a person, `decision` (`reason`, `decidedBy`, `decidedAt`).

### Submit order

The service answers with the first failure:

1. 401, 403
2. 422 for invalid or unknown fields (every invalid field is named; Fleet is not called)
3. 422 naming `customerId` for an unknown customer
4. Fleet lookup with the caller's own token: 422 naming `vehicleId` when Fleet says 404, 409 when the vehicle is not `IN_STOCK`, 503 when Fleet fails, times out (2 s) or is unreachable
5. 422 naming `downPayment` when it exceeds the list price

Nothing is stored on a failure. Two applications for one car can both pass; the contract saga reserves the car later.

### Decide order

401, 403, then 422 (`decision`, `reason` of 1 to 500 characters, `version`), 404, then 409 when the application is not in review or `version` is stale. Two parallel decisions with the same version give one 200 and one 409. `decidedBy` is the token's `preferred_username`.

## Tenants

Customers and applications belong to the tenant in the caller's token ([ADR 0023](../adr/0023-tenant-model.md),
[ADR 0024](../adr/0024-tenant-data-isolation.md)). Another tenant's customer is a 404, email and registration number are
unique per tenant, and a token without a valid `tenant_id` gets 403. The vehicle check forwards the caller's token to
Fleet, so it runs in the same tenant.

## Scoring rule

The rule is fixed and runs without an external call.

- estimate = (list price - down payment) / term, rounded half-up to cents
- burden = (obligations + estimate) / income, rounded half-up to 4 decimals; limits compare the rounded burden
- score = 100 x (1 - burden), rounded half-up, clamped to 0..100

| Burden (inclusive limits) | Person        | Company       |
|---------------------------|---------------|---------------|
| `APPROVED`                | up to 0.3500  | up to 0.1000  |
| `IN_REVIEW`               | up to 0.5000  | up to 0.2000  |
| `REJECTED`                | above         | above         |

A down payment below 10 % of the list price turns `APPROVED` into `IN_REVIEW`. `reasons` lists each rule that set the outcome.

Worked example: a person with income 4000.00 and obligations 300.00 applies for a 24000.00 car with 4800.00 down over 48 months. The estimate is (24000.00 - 4800.00) / 48 = 400.00. The burden is (300.00 + 400.00) / 4000.00 = 0.1750, within the 0.3500 limit. The score is 100 x 0.8250 = 82.5, rounded to 83. The down payment is 20 %, so the status is `APPROVED`. With 1000.00 down over 60 months the estimate is 383.33 and the burden 0.1708, still within the limit, but 1000.00 is below 10 % of the price, so the status is `IN_REVIEW`.

## Try it with curl

The calls go through the shell origin and need the full stack (`scripts/infra.sh up --app`). Sign in with the cookie jar from [security](../security.md#call-the-api-with-curl), once as `sales` (`JAR`, `XSRF`) and once as `credit` (`JAR_CREDIT`, `XSRF_CREDIT`; run the same steps with `username=credit`). A vehicle to apply for must be `IN_STOCK`: register one as `fleet` (see the [Fleet guide](fleet.md#api)) and keep its `id` as `VEHICLE`.

Register a person as `sales`. Returns 201 with `Location: /api/customers/<id>`. Use an email that is not registered yet. A company sends `kind` `COMPANY`, `companyName` and `registrationNumber` instead of the person fields.

```bash
curl -i -b "$JAR" -H "X-XSRF-TOKEN: $XSRF" -X POST http://localhost:3000/api/customers \
  -H 'Content-Type: application/json' \
  -d '{"kind":"PERSON","firstName":"Anna","lastName":"Meyer","dateOfBirth":"1990-05-17","email":"anna.meyer.1@example.com"}'
CUSTOMER=<id from the response>
```

Submit the worked example above (24000.00 car, 4800.00 down, 48 months). Returns 201 with `status` `APPROVED`, `score` 83 and `paymentEstimate` `400.00`. The car's list price must be 24000.00 for those numbers.

```bash
curl -i -b "$JAR" -H "X-XSRF-TOKEN: $XSRF" -X POST http://localhost:3000/api/applications \
  -H 'Content-Type: application/json' \
  -d "{\"customerId\":\"$CUSTOMER\",\"vehicleId\":\"$VEHICLE\",\"termMonths\":48,\"downPayment\":\"4800.00\",\"monthlyIncome\":\"4000.00\",\"monthlyObligations\":\"300.00\"}"
```

The same call with `"termMonths":60` and `"downPayment":"1000.00"` returns `IN_REVIEW`. Decide it as `credit` with the application `id` and its `version`. Returns 200 with `status` `APPROVED` and `decision.decidedBy` `credit`.

```bash
APP=<id of the IN_REVIEW application>
curl -b "$JAR_CREDIT" -H "X-XSRF-TOKEN: $XSRF_CREDIT" -X POST http://localhost:3000/api/applications/$APP/decision \
  -H 'Content-Type: application/json' \
  -d '{"decision":"APPROVED","reason":"Stable employment, confirmed by phone","version":0}'
```

Read back. Returns 200.

```bash
curl -b "$JAR" "http://localhost:3000/api/customers?q=meyer"
curl -b "$JAR" "http://localhost:3000/api/applications?status=APPROVED"
```

## Screens

The `customers` remote has three application screens next to the customer list, registration and detail.

![Customers list](../screenshots/customers-list.png)

![Application detail](../screenshots/application-detail.png)


- New application (`/customers/:id/apply`, `sales`): pick an in-stock vehicle (the first 100 from `GET /api/fleet/vehicles?status=IN_STOCK&size=100`), enter term, down payment, income and obligations. The monthly estimate appears while typing, computed in integer cents with the same rounding as the service (display only; the service's value wins), and is hidden while the term is outside 12 to 60 or a field is empty. A 409 shows "This vehicle is no longer in stock" and keeps the form.
- Applications (`/customers/applications`): table with a status filter; it opens on "In review" for `credit-officer`, on "All" for others.
- Application detail (`/customers/applications/:id`): customer, vehicle snapshot, amounts, estimate, score, status, reasons and the decision. `credit-officer` and `admin` get "Decide" on an application in review; it opens the dialog "Decide application" with a required reason and Approve and Reject. A 409 reloads the application; if it is still in review the dialog stays open and says it was changed by someone else, otherwise the dialog closes and the page says so. Escape, Cancel and Close discard the dialog; Enter in Reason does nothing; a 422 marks Reason; a 403 shows one alert in the dialog; a 404 shows the not-found view. After a decision the dialog closes, the status region says "Application Approved" (or "Rejected") and focus moves to the h1.

## Accessibility

- Every screen renders one `<h1>` outside its loading, error and 404 branches, so it keeps focus. `useScreenTitle` from `@erp/ui` sets the title (`Customers · Customers`, `Register customer · Customers`, the customer's name, `Applications · Customers`, `New application · Customers`, `Application · Customers`; `Loading: …` and `Error: …` prefixes while loading or after a failed load; a 404 is its own state with the heading "Customer not found" or "Application not found") and moves focus to the h1 after a navigation, not on first load.
- The customer, applications and a customer's applications tables have a visually hidden caption ("Customers", "Applications") and `scope="col"` headers. Their wrapper becomes a focusable named region only while it overflows (`TableRegion` from `@erp/ui`).
- The search field has a visually hidden label "Search customers" and no placeholder. Status stays text ("In review", "Approved", "Rejected"); colour only reinforces it.
- One visually hidden `role="status"` per screen: "Loading customers…", then "{n} customers" 500 ms after the list settled; on the customer detail "Loading customer…", then "Customer {name}"; on the application detail "Loading application…", then "Application {status}". Errors use the screen's `role="alert"`, which exists only while there is an error.
- Field errors (Register, Apply, the decision reason) set `aria-invalid` and `aria-describedby` only while the error exists, and focus goes to the first invalid field.
- Text on the page background sits on the sand page (title, pager, section headings); inputs have an opaque fill and 3:1 borders, links use `accent-hi`, row links and the Kind radios are at least 24 px.

## Run it

```bash
scripts/infra.sh up
./gradlew :services:customer-service:bootRun        # API on http://localhost:8082
```

`FLEET_SERVICE_URL` (default `http://localhost:8081`) points at fleet-service. Run Fleet too to submit applications.
