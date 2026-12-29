[![Ministry of Justice Repository Compliance Badge](https://github-community.service.justice.gov.uk/repository-standards/api/hmpps-prisoner-pay-api/badge?style=flat)](https://github-community.service.justice.gov.uk/repository-standards/hmpps-prisoner-pay-api)
[![Docker Repository on ghcr](https://img.shields.io/badge/ghcr.io-repository-2496ED.svg?logo=docker)](https://ghcr.io/ministryofjustice/hmpps-prisoner-pay-api)
[![API docs](https://img.shields.io/badge/API_docs-view-85EA2D.svg?logo=swagger)](https://prisoner-pay-api-dev.hmpps.service.justice.gov.uk/swagger-ui/index.html?configUrl=/v3/api-docs/swagger-config)

# hmpps-prisoner-pay-api

The Prisoner Pay API stores prisoner pay-status periods and prison pay rates, and processes payment
entries. See the [architecture and implementation documentation](docs/README.md) for the API, UI,
orchestration service, data model and current payment-processing scope.

## Retirement job

`RETIRE_PRISONERS` runs at **00:01 Europe/London in dev** via a Kubernetes CronJob. It is disabled
by default in other environments. It searches active prisons from `prison_configuration` and records
`RETIRED` pay-status periods starting on the job's run date, with no end date and `PRISONER_PAY_API`
as the creator. Retirement periods support manual create, update and delete through the existing
period endpoints using the same date rules as long-term sick periods. Retirement pay rates can be
amended, and eligible retirement periods generate weekday payments. No dedicated early-retirement workflow
is implemented.

The inclusive `toDob` follows the legislated [State Pension age timetable](https://www.gov.uk/government/publications/state-pension-age-timetable/state-pension-age-timetable),
including the transitions to ages 67 and 68. For example, on 7 December 2026 the cutoff is
5 August 1960. The calculation supports run dates from 6 October 2020 and the timetable is
maintained in code; future changes to legislation must be reflected there.
See the [retirement transition rules](docs/06-retirement-transition.md) for cohort tables and
boundary examples.

Set `PRISONER_SEARCH_URL` for the target environment; dev uses
`https://prisoner-search-dev.prison.service.justice.gov.uk`. Requests use an HMPPS Auth
client-credentials token from `api.client.id` / `api.client.secret` (environment variables
`API_CLIENT_ID` / `API_CLIENT_SECRET`), with `read` scope. The client
must have `ROLE_PRISONER_IN_PRISON_SEARCH` or `ROLE_PRISONER_SEARCH`. Configure the matching
`HMPPS_AUTH_URL` when running locally.

The configuration table is seeded with the supplied prison list. All prisons are initially
inactive for retirement processing. To enable a prison, for example:

```sql
update prison_configuration set retirement_active = true where prison_id = 'RSI';
```

The retirement rate is stored in whole pence **per day**, with a minimum of 65p (£3.25 per
five-day week). A migration seeds configured prisons at 65p from 10 December 2026; new prison
configurations require a separate initial-rate provisioning process. Sick-pay rates remain in pence
per session. Existing pay-rate rules permit one scheduled future rate per prison and type.
The payment job pays one retirement daily rate per weekday. For overlapping special-pay periods it
chooses the highest daily total, preferring retirement on a tie; its usual lookback and
existing-payment checks apply.

Only active rows are processed. A `RETIRED` period covering the run date prevents another insertion
for that prisoner, even if recorded at a different prison. Ended and future periods do not prevent
insertion. The trigger publishes one SQS message per active prison and returns once the messages are
accepted, not when processing completes. Failed sends are retried; a remaining send failure fails the
trigger. The listener retrieves all search pages before saving a prison's periods transactionally.
Processing failures are retried through SQS and can reach the dead-letter queue; retries skip existing
covering periods. Concurrent job writes are serialized.
Existing periods are checked in bulk for up to 1,000 candidate prisoner numbers per query, and new
periods are saved together with a single explicit flush per prison. The job logs its elapsed time on
success or failure. Manual creation rejects another period while the prisoner has an unended period
of the same type in the same prison, including a future period. Different status types may overlap.
Periods in another prison do not block manual creation; transfers are handled separately. 
Concurrent manual creates are serialized per prisoner, prison and type, 
but the job's separate lock does not prevent manual creation from racing with the job.
Early retirement is retained through its inclusive end date; the next eligible job run after expiry
creates a new open-ended retirement period without changing the historical record.

The internal trigger is `POST /job-admin/run/RETIRE_PRISONERS`; it must remain blocked at the
external ingress. Dev's scheduled downtime may overlap 00:01: ensure the API, Auth and Prisoner
Search are available then for the job to complete.

## Building the project

Tools required:

* JDK 25 (the Gradle build uses a Java 25 toolchain)
* [Docker](https://www.docker.com/)
* [Docker Compose](https://docs.docker.com/compose/)

The Gradle wrapper downloads and runs the required Gradle version; a separate Gradle installation
is not required. Kotlin is managed by the Gradle plugins (currently Kotlin 2.4.21). The local
PostgreSQL 19 and LocalStack services are provided by Docker Compose, so you do not need to install
PostgreSQL separately.

Useful tools that can be installed, using [Homebrew](https://brew.sh/), but are not essential:

* [kubectl](https://kubernetes.io/docs/reference/kubectl/) - not essential for building the project but will be needed for other tasks.
* [k9s](https://k9scli.io/) - a terminal-based UI to interact with your Kubernetes clusters.
* [jq](https://jqlang.github.io/jq/) - a lightweight and flexible command-line JSON processor.
* [AWS CLI](https://aws.amazon.com/cli/) - useful if running [LocalStack](https://www.localstack.cloud/), interrogating queues, etc.

## Build and test

```bash
./gradlew clean build
```

Integration tests use WireMock HMPPS Auth and Prisoner Search servers on dynamically allocated ports,
including stubbed client-credentials tokens. They do not need real Auth or Prisoner Search services
or client credentials, and can run while the local Auth container uses port 8090.

## Running the service locally

The `local` Spring profile contains the local database, LocalStack and HMPPS Auth settings. No `.env`
file is loaded by the application.

Start PostgreSQL and LocalStack:

```bash
docker compose up -d --remove-orphans
```

Run the API with the local profile:

```bash
./gradlew bootRun --args='--spring.profiles.active=local'
```

The API listens on `http://localhost:8080`; health is available at `/health` and Swagger UI at
`/swagger-ui/index.html`. Stop the local dependencies with:

```bash
docker compose down
```

## Common gradle tasks

To list project dependencies, run:

```bash
./gradlew dependencies
```

To run the tests:

```bash
./gradlew test
```

To check for dependency updates, run:
```bash
./gradlew dependencyUpdates --warning-mode all
```

To run an OWASP dependency check, run:
```bash
./gradlew clean dependencyCheckAnalyze --info
```

#### KtLint

To run Ktlint check:
```bash
./gradlew ktlintCheck
```

To run Ktlint format:
```bash
./gradlew ktlintFormat
```

### Building and running the docker image locally

The `Dockerfile` relies on the application being built first. Steps to build the docker image:
1. Build the jar files
```bash
./gradlew clean assemble
```
2. Copy the jar files to the base directory so that the docker build can find them
```bash
cp build/libs/*.jar .
```
3. Build the Docker image
```bash
docker build -t prisoner-pay-api .
```
4. Run the docker image
```bash
./run-docker-local.sh
```