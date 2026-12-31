# 3. Database design

## Status

Current logical model, recorded descriptively. The diagram is selective, not a proposed schema or an
exhaustive database export.

## Persistence

The core API uses PostgreSQL through Hibernate / Spring Data JPA. Flyway applies versioned schema
migrations from `src/main/resources/db/migrations/common`. Hibernate does not own schema creation.
The orchestration API and UI do not persist pay-status periods, rates or payment records.

## Pay data

```mermaid
erDiagram
  pay_status_period {
    uuid id PK
    string prisoner_number
    string prison_code
    string type
    date start_date
    date end_date
    timestamp created_date_time
    string created_by
  }
  pay_rate {
    uuid id PK
    string prison_code
    string type
    date start_date
    int rate_pence
    timestamp created_date_time
    string created_by
    timestamp updated_date_time
    string updated_by
  }
  payment {
    uuid id PK
    string prison_code
    string prisoner_number
    date event_date
    string time_slot
    string payment_type
    timestamp payment_date_time
    int payment_amount_pence
    string reference UK
  }
  special_payment_day {
    string prisoner_number PK
    date event_date PK
  }
  prison_configuration {
    string prison_id PK
    boolean retirement_active
  }
```

The schema has no declared foreign-key relationship between these tables. A pay-status period and a
rate are associated by prison and type in application logic; a payment stores the resulting prison,
prisoner, event date, time slot, type and amount rather than a foreign key to its source period or
rate. Prisoner numbers and prison codes are stored identifiers; this API does not own the prisoner
master record.

| Table | Role | Notable indexes / constraints |
| --- | --- | --- |
| `pay_status_period` | Periods during which a prisoner has a pay status | Indexes on prisoner number, start date, end date and prison code |
| `pay_rate` | Effective-dated rates by prison and pay-status type | Unique `(prison_code, type, start_date)` constraint; indexes on prison code and start date |
| `payment` | Generated payment entries | Unique reference; unique special-payment prisoner/date/slot (including null); indexes on prisoner number, prison code, event date and payment timestamp |
| `special_payment_day` | Transactional special-payment claim | Primary key `(prisoner_number, event_date)` |
| `prison_configuration` | Enables retirement processing per prison | `prison_id` primary key; all seeded prisons are inactive |

Rates and payment amounts are integers measured in pence. Retirement rates are per day; sick-pay
rates are per session. Daily retirement payments have no time slot. A payment reference is generated when a
payment is issued. Special-payment workers claim a prisoner/date using the primary key and insert
the claim and payment rows in the same transaction. The partial unique index on special-payment
slots also treats null slots as equal. See
[payment recovery and rollout](04-payment-job.md#idempotency-and-recovery).
There is no database overlap constraint on retirement periods. The job serializes its own writes
using prison configuration row locks, but manual creation does not acquire those locks.

## History, audit and data sensitivity

The period and rate entities record creation attribution. Rate changes additionally record the last
updater and update time. Payment rows include prisoner number and payment details. These records
contain sensitive operational data and should be handled accordingly.

The schema migrations do not define a general history table for pay-status periods or payments.
Do not assume that deleting a future period or rate leaves an application-level audit copy.

## Change considerations

When changing persistence, update the Flyway migration and JPA entity / repository behavior
together. Check service validation, API DTOs, orchestrator mappings, payment calculations and
integration tests. Preserve effective-date semantics and the unique rate constraint. Do not rely on
Hibernate to create or alter the deployed schema.

## Sources

- [Entities](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/jpa/entity),
  [repositories](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/jpa/repository)
  and [Flyway migrations](../src/main/resources/db/migrations/common).
- [JPA / Flyway configuration](../src/main/resources/application.yml).

[Previous: Pay lifecycle](02-pay-lifecycle.md) | [Index](README.md) | [Next: Payment job](04-payment-job.md)
