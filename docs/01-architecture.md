# 1. Architecture overview

## Status

Current implementation, recorded descriptively. This is not a new architecture approval.

## Context

Prison staff use the Prisoner Pay UI to search for prisoners, manage pay-status periods and manage
prison-specific pay rates. The UI uses an orchestration API for read journeys that need prisoner
details and calls the Prisoner Pay API directly for writes. The Prisoner Pay API owns the pay data,
runs payment processing work and records retirement statuses.

## Implementation

```mermaid
flowchart LR
  staff(["Prison staff"]) --> ui["Prisoner Pay UI<br/>Express / TypeScript"]
  ui --> orch["Prisoner Pay Orchestration API<br/>Kotlin / Spring Boot"]
  ui --> api["Prisoner Pay API<br/>Kotlin / Spring Boot"]
  orch --> api
  orch --> search["Prisoner Search API"]
  api -->|"retirement candidate search"| search
  api --> db[("PostgreSQL<br/>pay periods, rates, payments, prison configuration")]
  cron["Kubernetes CronJobs"] -->|"internal job-admin triggers"| api
  api --> jobs["Prisoner pay jobs SQS"]
  jobs --> api
  ui --> auth["HMPPS Auth"]
  orch --> auth
  api --> auth
```

The Prisoner Pay API is the persistence and business-rule boundary for pay-status periods, pay
rates and generated payment records. Spring MVC resources delegate to services and JPA repositories;
Flyway migrations define the PostgreSQL schema. The API authenticates incoming JWTs and calls
Prisoner Search using client credentials for the retirement job.

The orchestration API reads pay data from the Prisoner Pay API and enriches pay-status periods with
prisoner details from Prisoner Search. It also exposes a candidate-search endpoint backed by
Prisoner Search. It does not own pay data.

The UI owns server-rendered staff journeys and browser sessions. It calls the orchestration API for
prisoner search and enriched reads, and calls the Prisoner Pay API for pay-status and rate writes.
These are separate service boundaries and credentials; the UI is not simply a proxy for either API.

## Authentication and trust boundaries

HMPPS Auth issues and validates OAuth tokens. The APIs authorize requests using role claims:

| Caller | Role used by checked-in API resources |
| --- | --- |
| UI client | `PRISONER_PAY__PRISONER_PAY_UI` |
| Orchestration API client | `PRISONER_PAY__PRISONER_PAY_ORCHESTRATOR_API` on core API reads |
| UI client on orchestration API | `PRISONER_PAY__PRISONER_PAY_UI` |

The UI uses its system client credentials for its service-to-service API calls. The orchestration
API obtains client-credentials tokens for both the core API and Prisoner Search. This does not
forward a staff member's browser identity as the API bearer token; staff attribution for core API
writes is derived from the authenticated request context, with a system-user fallback in the API.

Both CronJobs call internal job-admin endpoints. Those endpoints are marked as protected by
ingress rather than by a JWT role; the API security configuration and Helm ingress deny access to
that path externally. Do not treat these operational routes as public APIs.

## Consequences and current limits

Keeping persistence and pay rules in the core API allows both the UI and orchestration API to use the
same records. The orchestration API's read response depends on a successful Prisoner Search lookup;
its current service filters out pay-status records when the corresponding prisoner is absent from
the search response.

Payment processing is asynchronous after the internal trigger publishes one message per configured
prison to SQS. The checked-in implementation currently selects `BCI` and `RSI`, calculates only
special payments from pay-status periods, and persists records in PostgreSQL. Activity-attendance
payments, top-ups and external payment settlement are not implemented in the inspected service code.
See the [payment job](04-payment-job.md) for the limits and processing details.

The retirement CronJob publishes per-prison SQS messages. The listener searches enabled prisons and
records retirement periods without producing payments. See the [retirement job](../README.md#retirement-job).

## Sources

- [API resources](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/resource),
  [services](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/service) and
  [application configuration](../src/main/resources/application.yml).
- [UI API clients](https://github.com/ministryofjustice/hmpps-prisoner-pay-ui/tree/main/server/data)
  and [UI services](https://github.com/ministryofjustice/hmpps-prisoner-pay-ui/tree/main/server/services).
- [Orchestration API resources](https://github.com/ministryofjustice/hmpps-prisoner-pay-orchestrator-api/tree/main/src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayorchestratorapi/resource),
  [clients](https://github.com/ministryofjustice/hmpps-prisoner-pay-orchestrator-api/tree/main/src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayorchestratorapi/client)
  and [service configuration](https://github.com/ministryofjustice/hmpps-prisoner-pay-orchestrator-api/blob/main/src/main/resources/application.yml).

[Index](README.md) | [Next: Pay lifecycle](02-pay-lifecycle.md)
