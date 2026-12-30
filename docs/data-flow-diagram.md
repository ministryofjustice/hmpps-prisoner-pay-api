# Prisoner pay data flow

The diagrams describe the checked-in service boundaries and flows. They are not a deployment
topology verification.

## Context and trust boundaries

```mermaid
flowchart LR
  staff(["Prison staff"]) -->|"Browser session"| ui["Prisoner Pay UI"]
  ui -->|"System client token"| orch["Prisoner Pay Orchestration API"]
  ui -->|"System client token"| api["Prisoner Pay API"]
  orch -->|"Client-credentials token"| api
  orch -->|"Client-credentials token"| ps["Prisoner Search API"]
  api -->|"Client-credentials token; retirement search"| ps
  api --> db[("PostgreSQL")]
  cron["Kubernetes CronJobs"] -->|"Internal service; blocked at external ingress"| job["POST /job-admin/run/{jobName}"]
  job --> api
  api --> sqs["prisonerpayjobs SQS"]
  sqs --> api
  auth["HMPPS Auth"] -. "OAuth / JWKS" .-> ui
  auth -. "OAuth / JWKS" .-> orch
  auth -. "OAuth / JWKS" .-> api
```

The staff browser session, service client credentials, internal job trigger and SQS queue are
different trust boundaries. The CronJob endpoint is protected by ingress configuration rather than
an application JWT role. Queue access is governed by AWS / service configuration, not by the REST
role annotations.

## Staff read and write flow

```mermaid
sequenceDiagram
  actor Staff as Prison staff
  participant UI as Prisoner Pay UI
  participant Orch as Orchestration API
  participant Pay as Prisoner Pay API
  participant Search as Prisoner Search API
  participant DB as PostgreSQL

  Staff->>UI: Open pay journey / search prisoner
  UI->>Orch: GET candidate-search or pay-status/rate data
  Orch->>Search: Search or load prisoner details
  Orch->>Pay: Read pay periods or rates
  Pay->>DB: Query owned pay data
  Orch-->>UI: Return search results / enriched pay data
  UI->>Pay: POST / PATCH pay period or PUT / DELETE rate
  Pay->>DB: Validate and persist change
  Pay-->>UI: Return updated result
```

The UI sends pay writes directly to the core API. The orchestration API is an enrichment and read
boundary for the documented flows, not a proxy through which those writes pass.

## Scheduled payment flow

```mermaid
sequenceDiagram
  participant Cron as Kubernetes CronJob
  participant Pay as Prisoner Pay API
  participant SQS as prisonerpayjobs queue
  participant Worker as SQS listener
  participant DB as PostgreSQL

  Cron->>Pay: Internal POST /job-admin/run/MAKE_PAYMENTS
  Pay->>SQS: Publish one event per configured prison
  Pay-->>Cron: Return after publish attempts
  SQS-->>Worker: Deliver queued event
  Worker->>DB: Read period / rate / existing payment data
  Worker->>DB: Insert generated payment record(s)
```

The HTTP trigger's success is not proof that queued work completed. The current calculation only
creates special-pay entries for the configured prisons and implemented pay-status rules. It does
not transfer funds to a payment provider.

## Scheduled retirement flow

```mermaid
sequenceDiagram
  participant Cron as Retirement CronJob
  participant Pay as Prisoner Pay API
  participant Queue as prisonerpayjobs SQS
  participant Search as Prisoner Search API
  participant DB as PostgreSQL

  Cron->>Pay: Internal POST /job-admin/run/RETIRE_PRISONERS
  Pay->>DB: Read retirement-active prisons
  loop Each active prison
    Pay->>Queue: Publish retirement event
  end
  Pay-->>Cron: Return when events are accepted
  loop Each event
    Queue->>Pay: Deliver retirement event
    Pay->>Search: Fetch pages using pension-age date-of-birth cutoff
    Pay->>DB: Check and insert missing retirement periods
  end
```

Each prison's writes are transactional. Processing failures are retried via SQS and can reach the
dead-letter queue; a successful trigger does not confirm completion.

[Index](README.md) | [High-level design](high-level-design.md)
