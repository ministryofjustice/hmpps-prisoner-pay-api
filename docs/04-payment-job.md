# 4. Payment job and scheduled processing

This document describes the payment and retirement CronJobs defined in the API's
[Helm templates](../helm_deploy/hmpps-prisoner-pay-api/templates). Payment and retirement processing use queued
per-prison work. Schedules reflect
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
instance. It routes `MAKE_PAYMENTS` and `RETIRE_PRISONERS` messages to their respective handlers.
Processing failures propagate to the queue for redelivery and eventual dead-lettering.

## Payment calculation currently implemented

`PaymentService` looks back seven days by default, configurable with
`prisoner.pay.api.make.payments.days.back`. It processes dates from `today - daysBack` through
yesterday, inclusive. For each date it:

1. Reads pay-status periods for the prison and date.
2. Selects prisoners with a payable period and looks up the active rate for each applicable type.
3. Calculates special payments and, if any are due, claims the prisoner/date by inserting a row into
   `special_payment_day`.
4. Inserts the payment sessions in the same transaction as the claim, committing all or none.

Current sick-pay period rules produce AM and PM sessions on weekdays. `RETIRED` periods produce one
daily payment with no session slot from Monday to Friday. For overlapping special-pay periods the
job pays the highest daily total, preferring retirement on a tie. If any applicable rate is missing,
the job logs a warning and makes no new special payment for that prisoner and date because it cannot
compare totals. `PaymentIssuer` generates a reference and is configured to retry Hibernate
constraint violations up to three times with backoff, retrying the entire prisoner/date transaction.

Activity attendance is represented by an empty placeholder set. Activity payments, top-ups and a
complete prior-payment / idempotency check for those future payment types are TODOs. Payment records are
database entries; no external payment settlement call appears in this API implementation.

## Idempotency and recovery

Previously two workers could both read an empty payment set and insert duplicates. A failure after
the first separately committed sick-pay session also caused retries to skip the second session.

The primary key on `special_payment_day` permits only one claim for a prisoner/date. Concurrent
inserts wait for the other transaction: after a commit, the losing worker skips the day; after a
rollback, it can claim and process it. The claim and all payment sessions commit together, so a
failure between sessions rolls everything back and a retry can start again. A calculation with no
payments creates no claim, allowing a later retry after missing rates or other inputs are corrected.
Previously completed prisoner/dates stay committed if a later one fails.

A partial unique index separately prevents duplicate special-payment slots, including duplicate
daily retirement payments with null slots. The claim prevents competing workers from creating
different payment sets, such as retirement and sick pay for the same day. This requires all
special-payment writers to use the claim protocol; the slot index alone does not prevent a daily
payment and a session payment coexisting. Periods and rates are read before the claim and are not
locked against concurrent edits. No external settlement call is implemented here.

### Existing records and operations

The design assumes a clean pre-live payment dataset. The migration does not create claims for
previously persisted payments or repair partials; existing duplicate slots also prevent creation of
the unique index. Before enabling the new worker, stop old workers and resolve or reset any existing
test payment data and corresponding claims together. Do not mix versions: older workers do not use
the claim. Do not independently delete claims or payment rows, since that can cause either duplicate
processing or a permanently skipped payment. Investigate failures and DLQ messages before replay;
the normal retry window is limited by `days.back`.

## Completion and failure checks

There are separate outcomes to verify:

1. **Kubernetes trigger:** check whether the CronJob and Pod ran and whether the internal HTTP trigger
   returned successfully. The trigger publishes messages; it does not wait for payment calculations.
2. **Queue processing:** inspect the configured SQS queue and DLQ, consumer logs and message failures.
   A successful trigger does not establish that each queued message was processed.
3. **Business outcome:** inspect persisted payment rows and relevant period/rate data. The current
   code can skip payment creation when no periods, applicable rate, or qualifying weekday exists.

Before retrying, establish whether a message was accepted or processed and review any existing
payment rows. The transaction protects each prisoner/date, not the entire prison job. An "Issuing
payment" log line is emitted before commit and does not by itself prove a row was committed.

## Retirement job

The separate `retire-prisoners` CronJob is disabled by default and enabled in dev at 00:01
`Europe/London`. It uses `concurrencyPolicy: Forbid` and calls
`POST /job-admin/run/RETIRE_PRISONERS` through the internal service. The trigger publishes one SQS
message per enabled prison, retrying unaccepted sends up to three times. It does not wait for processing.
Its Job uses the same deadline, retry, history
and retention settings as the payment Job.

The job searches each retirement-active prison using an inclusive date-of-birth cutoff based on the
State Pension age timetable, then records missing `RETIRED` periods in a transaction per prison.
Prisons are processed independently and committed work remains if another message fails. Logs include
the number inserted per prison and publishing duration. The CronJob policy and job-write lock do not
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
