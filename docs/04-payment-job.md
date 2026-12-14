# 4. Payment job and scheduled processing

This document describes the payment and retirement CronJobs defined in the API's
[Helm templates](../helm_deploy/hmpps-prisoner-pay-api/templates). Payment processing uses queued
per-prison work; retirement processing runs in the API during the trigger request. Schedules reflect
checked-in configuration, not verification of live cluster state.

## Schedule and trigger

The `make-payments` CronJob's base schedule is `0 2 * * *`; the dev values
override it with `*/10 * * * *`. No `timeZone` is set in the template, so the cron expression is
interpreted in the Kubernetes controller manager's time zone. The chart comment says 3am, which
differs from the configured 02:00 expression; treat the expression and environment values as the
checked-in configuration, not the comment.

The CronJob runs a tools-container command that sends:

```text
POST http://hmpps-prisoner-pay-api/job-admin/run/MAKE_PAYMENTS
```

The Kubernetes Job has `concurrencyPolicy: Replace`, a 12-hour starting deadline, backoff limit 2,
one-hour active deadline, `restartPolicy: Never`, and keeps five successful and five failed Jobs for
four days. Its curl command uses `--fail --retry 2`. These policies govern the trigger Pod; they do
not cancel work already accepted by SQS.

`/job-admin/**` bypasses JWT authentication in the API's security configuration and is marked
`ProtectedByIngress`. Helm denies this route at the external ingress. Preserve this boundary when
changing the trigger or deployment configuration.

## Trigger and worker lifecycle

```mermaid
sequenceDiagram
  participant Cron as Kubernetes CronJob
  participant API as Internal job-admin endpoint
  participant Runner as JobRunner / handler
  participant Queue as prisonerpayjobs SQS
  participant Listener as JobsSqsListener
  participant Pay as PaymentService
  participant DB as PostgreSQL

  Cron->>API: POST /job-admin/run/MAKE_PAYMENTS
  API->>Runner: Find and execute MAKE_PAYMENTS
  Runner->>Queue: Publish one message per configured prison
  API-->>Cron: Return after trigger execution
  Queue->>Listener: Deliver MAKE_PAYMENTS event
  Listener->>Pay: Process payments for prison
  Pay->>DB: Read periods, rates and prior payment entries
  Pay->>DB: Persist generated payment entries
```

The trigger handler currently creates a batch ID and start timestamp, then publishes one SQS event
for each hard-coded prison (`BCI` and `RSI`). It makes up to three send attempts for each message,
retrying only messages the SQS client did not accept. If one or more remain unaccepted, the trigger
throws an exception. SQS acceptance only confirms queueing, not payment processing completion.

The listener is configured for up to six messages per poll and six concurrent messages per listener
instance. It handles `MAKE_PAYMENTS` messages by calling `PaymentService.processPayments(prisonCode)`
and rejects `RETIRE_PRISONERS` messages; retirement runs through the job runner rather than SQS.

## Payment calculation currently implemented

`PaymentService` looks back seven days by default, configurable with
`prisoner.pay.api.make.payments.days.back`. It processes dates from `today - daysBack` through
yesterday, inclusive. For each date it:

1. Reads pay-status periods for the prison and date.
2. Selects prisoners with a payable period and looks up the active rate for each applicable type.
3. If there are no existing payment rows for that prisoner and event date, calculates special
   payments for an active period.
4. Issues each calculated payment as a separate database transaction.

Current sick-pay period rules produce AM and PM sessions on weekdays. `RETIRED` periods produce one
daily payment with no session slot from Monday to Friday. For overlapping special-pay periods the
job pays the highest daily total, preferring retirement on a tie. If any applicable rate is missing,
the job logs a warning and makes no special payment for that prisoner and date because it cannot
compare totals. `PaymentIssuer` generates a reference and makes up to three attempts on database
constraint violations with backoff.

Activity attendance is represented by an empty placeholder set. Activity payments, top-ups and a
complete prior-payment / idempotency check are TODOs in the payment service. Payment records are
database entries; no external payment settlement call appears in this API implementation.

## Completion and failure checks

There are separate outcomes to verify:

1. **Kubernetes trigger:** check whether the CronJob and Pod ran and whether the internal HTTP trigger
   returned successfully. The trigger publishes messages; it does not wait for payment calculations.
2. **Queue processing:** inspect the configured SQS queue and DLQ, consumer logs and message failures.
   A successful trigger does not establish that each queued message was processed.
3. **Business outcome:** inspect persisted payment rows and relevant period/rate data. The current
   code can skip payment creation when no periods, applicable rate, or qualifying weekday exists.

Before retrying, establish whether a message was accepted, processed, or partially persisted.
Payment rows are issued individually, and the current prior-payment check is broader than a
per-session uniqueness constraint; do not assume exactly-once processing.

## Retirement job

The separate `retire-prisoners` CronJob is disabled by default and enabled in dev at 00:01
`Europe/London`. It uses `concurrencyPolicy: Forbid` and calls
`POST /job-admin/run/RETIRE_PRISONERS` through the internal service. The trigger runs the retirement
job synchronously rather than publishing SQS messages. Its Job uses the same deadline, retry, history
and retention settings as the payment Job.

The job searches each retirement-active prison using an inclusive date-of-birth cutoff based on the
State Pension age timetable, then records missing `RETIRED` periods in a transaction per prison.
If a later prison fails, earlier committed prisons remain processed. Logs include the number inserted
per prison and total elapsed time, including on failure. The CronJob policy and job-write lock do not
protect against manual period creation racing with the job.

See the [retirement job configuration and eligibility details](../README.md#retirement-job).

## Sources

- [CronJob template](../helm_deploy/hmpps-prisoner-pay-api/templates/process-payments-cronjob.yaml),
  [retirement CronJob](../helm_deploy/hmpps-prisoner-pay-api/templates/retire-prisoners-cronjob.yaml),
  [base values](../helm_deploy/hmpps-prisoner-pay-api/values.yaml) and
  [dev overrides](../helm_deploy/values-dev.yaml).
- [Job controller](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/resource/JobController.kt),
  [runner](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/job/JobRunner.kt),
  [payment handler](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/job/MakePaymentsJobHandler.kt),
  [retirement handler](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/job/RetirePrisonersJobHandler.kt),
  [SQS listener](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/job/JobsSqsListener.kt)
  and [SQS service](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/job/JobsSqsService.kt).
- [Payment services](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/service/payment).

[Previous: Database design](03-database-design.md) | [Index](README.md) | [Next: External API calls](05-external-api-calls.md)
