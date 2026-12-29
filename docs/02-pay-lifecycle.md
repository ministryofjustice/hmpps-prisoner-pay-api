# 2. Pay lifecycle and API surface

## Status

Current API implementation, recorded descriptively. This is not a complete business-process
specification or approval to change prisoner pay.

## Pay-status periods

A pay-status period associates a prisoner and prison with a status type and inclusive start/end
dates. The end date is optional. The types currently defined are `LONG_TERM_SICK`,
`SHORT_TERM_SICK` and `RETIRED`. `RETIRED` is recorded automatically by the retirement job described in the
[project README](../README.md#retirement-job). Retirement pay is a daily amount, not a session rate.
Retirement periods also support manual create, update and delete under the same date rules as
long-term sick periods. Retirement rates can be amended; a dedicated early-retirement workflow
is not implemented.

The UI creates, updates and deletes pay-status periods through the core API. The orchestration API
provides read endpoints used by UI journeys; for period reads it combines API records with prisoner
identity details from Prisoner Search. The UI also uses the orchestrator's candidate-search endpoint.

| Service | Method and path | Purpose | Required role |
| --- | --- | --- | --- |
| Core API | `POST /pay-status-periods` | Create a period | `PRISONER_PAY__PRISONER_PAY_UI` |
| Core API | `PATCH /pay-status-periods/{id}` | Update a period | `PRISONER_PAY__PRISONER_PAY_UI` |
| Core API | `DELETE /pay-status-periods/{id}` | Delete an eligible future period | `PRISONER_PAY__PRISONER_PAY_UI` |
| Core API | `GET /pay-status-periods/{id}` | Retrieve a period | `PRISONER_PAY__PRISONER_PAY_ORCHESTRATOR_API` |
| Core API | `GET /pay-status-periods` | Search by `latestStartDate`, optional `prisonCode`, `type` and `activeOnly` | `PRISONER_PAY__PRISONER_PAY_ORCHESTRATOR_API` |
| Orchestration API | `GET /pay-status-periods/{id}` | Retrieve period enriched with prisoner details | `PRISONER_PAY__PRISONER_PAY_UI` |
| Orchestration API | `GET /pay-status-periods` | Search periods by required `prisonCode`, `latestStartDate`, optional `type` and `activeOnly` | `PRISONER_PAY__PRISONER_PAY_UI` |
| Orchestration API | `GET /prison/{prisonCode}/candidate-search?searchTerm=...` | Search prisoners for UI journeys | `PRISONER_PAY__PRISONER_PAY_UI` |

`activeOnly` defaults to `true`. The core API period search accepts a nullable prison code, whereas
the orchestration API requires one. The orchestrator bulk-loads prisoner data for returned periods
and omits periods for prisoner numbers not returned by Prisoner Search, logging the missing numbers.

The core API validates create, update and delete operations through type-specific rule registries.
Deletion is hard deletion and is limited to future periods; an end date cannot be before its start
date. Different status types may overlap for the same prisoner. Manual creation returns HTTP 400
if the prisoner already has an unended period of the same type in the same prison. The check
includes future periods and periods ending today: another period of that type can only be created
after the existing period's inclusive end date, even if the requested start date is later than
that end date. A new period may have no end date; it then blocks further creation of the same type
until it is ended and expires. Periods in another prison do not block creation; transfers are
handled separately. Users can amend the existing period's end date instead. Concurrent manual
creates for the same prisoner, prison and type are serialized by a transaction-scoped database
lock to prevent duplicates.
Per-type date rules are implemented in the relevant
[pay-status rule classes](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/service/paystatusperiod/rules).
The API source is authoritative for validation details.

## Pay rates

Rates are scoped by prison and pay-status type. The current rate for a date is selected by its
effective start date. The UI reads current and future rates through the orchestrator, then submits
rate changes directly to the core API.

| Service | Method and path | Purpose | Required role |
| --- | --- | --- | --- |
| Core API | `GET /pay-rates/prison/{prisonCode}` | Retrieve current and future rates | `PRISONER_PAY__PRISONER_PAY_ORCHESTRATOR_API` |
| Core API | `PUT /pay-rates/{id}` | Update the current rate or create a future rate | `PRISONER_PAY__PRISONER_PAY_UI` |
| Core API | `DELETE /pay-rates/{id}` | Delete an eligible future rate | `PRISONER_PAY__PRISONER_PAY_UI` |
| Orchestration API | `GET /pay-rates/prison/{prisonCode}` | Read rates for UI journeys | `PRISONER_PAY__PRISONER_PAY_UI` |

The update rules require a start date today or later, prevent changes to an already-future rate, and
allow at most one future rate for a prison and type. A rate effective today can be amended in place
when the requested start date is today. Deletion is restricted to future rates. Database uniqueness
also applies to `(prison_code, type, start_date)`.

Rates are integer amounts in pence. Sick-pay rates are per session; retirement rates are **per day**
and must be at least 65p, derived from the policy minimum of £3.25 per five-day week. The request
accepts whole pence only; fractional pence is rejected. Migration data includes sick-pay seed rates
for `BCI` and `RSI`, and retirement rates of 65p effective 10 December 2026 for prisons in
`prison_configuration` at migration time. New prison configurations require separate initial-rate
provisioning. These seed rows are not a complete statement of live rates.

## Payment records and maturity

The core API's `MAKE_PAYMENTS` job finds pay-status periods for a prison over a configurable lookback
window. For each eligible weekday in the period, a sick-pay period produces AM and PM payment
records at the active rate. A retirement period produces one payment at its daily rate, with no
session slot, on each Monday to Friday. For overlapping special-pay periods, the highest daily total
is paid; retirement is preferred if totals are equal. A missing rate prevents the comparison and no
special payment is made for that prisoner and date.
Existing payment records for the same prisoner and event date suppress
calculation of additional special payments for that date.

The current implementation has explicit TODOs for paid activity attendance, activity payments,
top-ups and a fuller previous-payment check. The job handler's prison list is currently hard-coded.
There is no payment REST controller or external settlement client in this repository; a persisted
payment row should not be read as evidence that money has been transferred.

See the [database design](03-database-design.md) for stored fields and the
[payment job](04-payment-job.md) for its asynchronous execution.

## Sources

- [Pay-status controller](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/resource/PayStatusPeriodController.kt),
  [rate controller](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/resource/PayRateController.kt),
  [services](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/service) and
  [type-specific rules](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/service).
- [Orchestration API resources](https://github.com/ministryofjustice/hmpps-prisoner-pay-orchestrator-api/tree/main/src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayorchestratorapi/resource)
  and [services](https://github.com/ministryofjustice/hmpps-prisoner-pay-orchestrator-api/tree/main/src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayorchestratorapi/service).
- [UI data clients](https://github.com/ministryofjustice/hmpps-prisoner-pay-ui/tree/main/server/data)
  and [route handlers](https://github.com/ministryofjustice/hmpps-prisoner-pay-ui/tree/main/server/routes).

[Previous: Architecture](01-architecture.md) | [Index](README.md) | [Next: Database design](03-database-design.md)
