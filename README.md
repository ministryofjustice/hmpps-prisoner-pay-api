# hmpps-prisoner-pay-api

[![repo standards badge](https://img.shields.io/badge/endpoint.svg?&style=flat&logo=github&url=https%3A%2F%2Foperations-engineering-reports.cloud-platform.service.justice.gov.uk%2Fapi%2Fv1%2Fcompliant_public_repositories%2Fhmpps-prisoner-pay-api)](https://operations-engineering-reports.cloud-platform.service.justice.gov.uk/public-report/hmpps-prisoner-pay-api "Link to report")
[![Docker Repository on ghcr](https://img.shields.io/badge/ghcr.io-repository-2496ED.svg?logo=docker)](https://ghcr.io/ministryofjustice/hmpps-prisoner-pay-api)
[![API docs](https://img.shields.io/badge/API_docs-view-85EA2D.svg?logo=swagger)](https://prisoner-pay-api-dev.hmpps.service.justice.gov.uk/swagger-ui/index.html?configUrl=/v3/api-docs/swagger-config)

The Prisoner Pay API stores prisoner pay-status periods and prison pay rates, and processes payment
entries. See the [architecture and implementation documentation](docs/README.md) for the API, UI,
orchestration service, data model and current payment-processing scope.

## Template updates

Last merged from [`hmpps-template-kotlin` `main`](https://github.com/ministryofjustice/hmpps-template-kotlin)
at commit [`ef46d655afc948d13ba69ff77742589d61bc381b`](https://github.com/ministryofjustice/hmpps-template-kotlin/commit/ef46d655afc948d13ba69ff77742589d61bc381b)
on 2 December 2026.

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
3. Build the docker image with required arguments
```bash
docker build -t prisoner-pay-api --build-arg GIT_REF=21345 --build-arg GIT_BRANCH=bob --build-arg BUILD_NUMBER=$(date '+%Y-%m-%d') .
```
4. Run the docker image
```bash
./run-docker-local.sh
```
docker run -e HMPPS_AUTH_URL="https://sign-in-dev.hmpps.service.justice.gov.uk/auth" <sha from step 3>
```
