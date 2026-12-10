# Prisoner pay documentation

Architecture documentation for the Prisoner Pay API and its
[frontend](https://github.com/ministryofjustice/hmpps-prisoner-pay-ui) and
[orchestration API](https://github.com/ministryofjustice/hmpps-prisoner-pay-orchestrator-api).

These documents describe the implementation in the related repositories, rather than a proposed
design or a verification of live infrastructure. Deployment values describe configuration in source
control. The API's checked-in code supports sick-pay and retirement periods and rates, and records
sick-pay payment entries; unfinished payment sources and integrations are called out explicitly.

## Reading guide

| Document | Purpose |
| --- | --- |
| [High-level design](high-level-design.md) | Components, responsibilities, dependencies, authentication and deployment |
| [Data flow diagram](data-flow-diagram.md) | UI, API, payment and retirement flows and their trust boundaries |
| [1. Architecture overview](01-architecture.md) | Service boundaries, API responsibilities and authentication |
| [2. Pay lifecycle and API surface](02-pay-lifecycle.md) | Current pay-status and rate workflows, endpoints and business rules |
| [3. Database design](03-database-design.md) | Pay-status periods, rates, payment records, prison configuration and schema evolution |
| [4. Payment job](04-payment-job.md) | Payment and retirement schedules, processing scope and failure checks |
| [5. External API calls](05-external-api-calls.md) | Calls made by the UI and orchestration API, and the core API's integrations |
| [6. Retirement transition rules](06-retirement-transition.md) | State Pension age cohorts, eligibility cutoffs and boundary examples |

Diagrams are maintained as Mermaid in Markdown. Database diagrams show selected logical
relationships, not an exhaustive physical schema.

## Status and maintenance

The documents are descriptive records of checked-in implementation, not evidence that an
architecture decision was formally approved. Update them when changing API ownership, roles,
downstream clients, persistence, scheduled jobs or deployment boundaries. Source code, API
contracts and environment-specific deployment configuration remain authoritative.

For developer setup and build commands, see the [project README](../README.md), the
[API HTTP client notes](../HTTP/README.md) and the companion repositories' READMEs:
[UI](https://github.com/ministryofjustice/hmpps-prisoner-pay-ui) and
[orchestration API](https://github.com/ministryofjustice/hmpps-prisoner-pay-orchestrator-api).
