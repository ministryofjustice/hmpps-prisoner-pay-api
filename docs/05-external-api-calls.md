# 5. External API calls

This document inventories business HTTP calls made by the Prisoner Pay UI and orchestration API,
alongside the integrations used by the core API. Paths are relative to each configured service base
URL. Exact contracts remain defined by the downstream APIs.

## Configuration and authentication

The APIs validate incoming JWTs using HMPPS Auth's JWKS endpoint. For service-to-service calls, the
orchestration API uses its client credentials to request `read` tokens for the Prisoner Pay API and
Prisoner Search API. The UI uses its configured HMPPS Auth system client for API calls, through the
shared `hmpps-rest-client`. These system-to-system calls are separate from the staff browser session.

The core API calls Prisoner Search from its retirement job, using a client-credentials token from
HMPPS Auth. It also uses HMPPS Auth for JWT verification and the HMPPS SQS library for its payment
work queue.

## UI calls

The UI client implementations use `asSystem()` for these service requests.

| Dependency | Method and path | UI use |
| --- | --- | --- |
| Orchestration API | `GET /pay-status-periods?latestStartDate=...&prisonCode=...&activeOnly=true` | List unended / active pay-status periods |
| Orchestration API | `GET /pay-status-periods/{id}` | Read a period with prisoner details |
| Orchestration API | `GET /prison/{prisonCode}/candidate-search?searchTerm=...` | Search for prisoners |
| Orchestration API | `GET /pay-rates/prison/{prisonCode}` | Read rates for the prison |
| Core API | `POST /pay-status-periods` | Create a pay-status period |
| Core API | `PATCH /pay-status-periods/{id}` | Amend a pay-status period |
| Core API | `PUT /pay-rates/{id}` | Update or create a pay rate |
| Core API | `DELETE /pay-rates/{id}` | Cancel a future pay-rate change |

The UI contains other configured dependencies, including HMPPS Auth, the DPS components API and
Prison API. They support authentication, shared UI components and application context; the table
above is the pay-domain API inventory. Do not interpret configured URLs as evidence that every
client is used by every page.

## Orchestration API calls

| Dependency | Method and path | Use |
| --- | --- | --- |
| Prisoner Pay API | `GET /pay-status-periods/{id}` | Retrieve source period data |
| Prisoner Pay API | `GET /pay-status-periods?prisonCode=...&latestStartDate=...&activeOnly=...` | Search source period data |
| Prisoner Pay API | `GET /pay-rates/prison/{prisonCode}` | Retrieve pay rates |
| Prisoner Search API | `GET /prisoner/{prisonerNumber}` | Enrich an individual pay-status period |
| Prisoner Search API | `POST /prisoner-search/prisoner-numbers` | Bulk-enrich periods returned from search |
| Prisoner Search API | `GET /prison/{prisonCode}/prisoners?term=...&size=50` | Candidate search |

The orchestration service filters out periods whose prisoner numbers are missing from the bulk
Prisoner Search response and logs a warning. A missing enrichment result is therefore not returned
as an un-enriched period.

## Core API infrastructure calls and messaging

The retirement job calls `GET /prison/{prisonId}/prisoners` with the calculated inclusive `toDob`,
`responseFields=prisonerNumber,dateOfBirth,prisonId`, and pagination sorted by prisoner number.
It processes only prisons with `retirement_active = true` in `prison_configuration`. An injected
authenticated WebClient obtains bearer tokens through the shared HMPPS `authorisedWebClient` helper.
The OAuth registration ID is `prisoner-pay-api`, matching the registration in `application.yml`.
Credentials use `api.client.id` and `api.client.secret` (environment variables `API_CLIENT_ID` and
`API_CLIENT_SECRET`). The request timeout defaults
to 20 seconds per page (`api.timeout`). Connection failures and HTTP 502 responses are retried
with exponential backoff, defaulting to two retries starting at 250 milliseconds, configured by
`prisoner-search.api.retry.max-retries` and `prisoner-search.api.retry.backoff-millis`.
Other HTTP errors are not retried by the client; exhausted failures propagate to the job. See the
[retirement job configuration](../README.md#retirement-job).

HMPPS Auth is configured as the API resource server's JWKS source and OAuth token endpoint. The API
also configures an Auth health client. Payment work is sent to the logical `prisonerpayjobs` SQS
queue and consumed by `JobsSqsListener`; queue messages are not HTTP calls and are not an external
payment-provider integration.

The core API still has no external payment settlement or activity attendance client. The orchestration API's
WebClients use the configured shared `api.timeout` (10 seconds by default) and health timeout (2
seconds by default); deployment and profile overrides may change URLs and values.

## Sources

- [UI API clients](https://github.com/ministryofjustice/hmpps-prisoner-pay-ui/tree/main/server/data),
  [UI config](https://github.com/ministryofjustice/hmpps-prisoner-pay-ui/blob/main/server/config.ts)
  and [service wiring](https://github.com/ministryofjustice/hmpps-prisoner-pay-ui/blob/main/server/data/index.ts).
- [Orchestration API clients](https://github.com/ministryofjustice/hmpps-prisoner-pay-orchestrator-api/tree/main/src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayorchestratorapi/client),
  [client configuration](https://github.com/ministryofjustice/hmpps-prisoner-pay-orchestrator-api/blob/main/src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayorchestratorapi/config/WebClientConfiguration.kt)
  and [OAuth configuration](https://github.com/ministryofjustice/hmpps-prisoner-pay-orchestrator-api/blob/main/src/main/resources/application.yml).
- [Core API application configuration](../src/main/resources/application.yml),
  [security configuration](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/config/ResourceServerConfiguration.kt)
  and [SQS implementation](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/job).

[Previous: Payment job](04-payment-job.md) | [Index](README.md)
