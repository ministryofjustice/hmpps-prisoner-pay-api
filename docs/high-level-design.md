# Prisoner pay high-level design

## Purpose and scope

The Prisoner Pay services support staff workflows for prisoner pay-status periods and prison pay
rates. The core API persists those records, records retirement statuses and currently generates
special-pay payment entries.
The UI, orchestration API and core API are deployed as separate services.

This document describes checked-in code and deployment templates. It is not a complete product
specification, an approved target architecture or a verification of live service configuration.

## Components and responsibilities

| Component | Technology | Responsibility | Data ownership |
| --- | --- | --- | --- |
| [Prisoner Pay UI](https://github.com/ministryofjustice/hmpps-prisoner-pay-ui) | Express / TypeScript, server-rendered templates | Staff-facing pay journeys; calls APIs using system credentials | Browser session and UI state |
| [Prisoner Pay Orchestration API](https://github.com/ministryofjustice/hmpps-prisoner-pay-orchestrator-api) | Kotlin / Spring Boot | Read facade; combines pay data with Prisoner Search details; candidate search | No pay-domain persistence |
| Prisoner Pay API (this repository) | Kotlin / Spring Boot, PostgreSQL, JPA / Flyway | Pay-status periods, retirement processing, pay rates, payment processing | Pay periods, rates, payment entries and prison configuration |
| HMPPS Auth | Shared platform service | User / client tokens, JWT signing keys | Authentication identities and grants |
| Prisoner Search API | Shared platform service | Prisoner identity data and candidate search | Prisoner records |
| AWS SQS | Queue | Asynchronous per-prison payment work | Messages until consumed / expired |
| Kubernetes CronJobs | Helm-managed workloads | Trigger payment and retirement jobs through internal API paths | No business data |

## Main dependencies

```mermaid
flowchart LR
  staff(["Staff"]) --> ui["Prisoner Pay UI"]
  ui --> orch["Orchestration API"]
  ui --> api["Prisoner Pay API"]
  orch --> api
  orch --> ps["Prisoner Search API"]
  api --> ps
  ui -.-> auth["HMPPS Auth"]
  orch -.-> auth
  api -.-> auth
  api --> db[("PostgreSQL")]
  cron["Kubernetes CronJobs"] --> api
  api --> sqs["AWS SQS"]
  sqs --> api
```

See the [data-flow diagrams](data-flow-diagram.md) for request sequences and trust boundaries.

## Authentication and authorization

The APIs validate bearer JWTs using HMPPS Auth. The UI, orchestration API and retirement job call services using
client credentials. Checked-in resource methods use the `PRISONER_PAY__PRISONER_PAY_UI` role for
UI operations and UI-facing orchestration endpoints, and
`PRISONER_PAY__PRISONER_PAY_ORCHESTRATOR_API` for core pay-data reads called by the orchestrator.
The internal `/job-admin/**` path is exempt from JWT authentication and must remain protected by
ingress rules.

These source-level role checks do not establish which roles are granted to clients in each live
environment. See the [architecture overview](01-architecture.md) for more detail.

## Deployment and configuration

The core API Helm chart deploys the application, configures its PostgreSQL connection and SQS queue
secrets, and defines the `make-payments` and `retire-prisoners` CronJobs. The default payment cron
expression is `0 2 * * *`; dev overrides it to run every ten minutes. The payment CronJob has no
declared timezone. Retirement processing is disabled by default and enabled in dev at 00:01
`Europe/London`. Environment values in [`helm_deploy`](../helm_deploy) describe checked-in
configuration, not current cluster state.

Local development settings and build instructions are in the [project README](../README.md). Local
PostgreSQL and LocalStack setup is provided by [`docker-compose.yml`](../docker-compose.yml).

## Implementation boundaries and caveats

- Pay data is owned by the core API; prisoner identity is read from Prisoner Search by the
  orchestration API and the core API's retirement job.
- The core API's current payment job is limited to hard-coded prisons `BCI` and `RSI`, implemented
  sick-pay periods and generated database entries.
- Activity payments, top-ups and external funds transfer are not implemented in the inspected core
  API code.
- The orchestration service currently filters out pay periods for prisoner numbers missing from
  Prisoner Search enrichment.
- A successful payment job trigger means messages were published/accepted, not that each message
  produced a payment record. The retirement trigger instead waits for its processing to complete.

## Related documentation

- [Architecture overview](01-architecture.md)
- [Pay lifecycle and API surface](02-pay-lifecycle.md)
- [Database design](03-database-design.md)
- [Payment job](04-payment-job.md)
- [External API calls](05-external-api-calls.md)
