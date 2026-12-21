#!/usr/bin/env bash

# Load environment variables from .env into the current shell environment.
# Using `set -a` + `source` handles values containing spaces, quotes and '='
if [ -f .env ]; then
  set -a
  # shellcheck disable=SC1091
  source .env
  set +a
fi

# Run the application with dev profile active (still uses the local database)
SPRING_PROFILES_ACTIVE=dev ./gradlew bootRun
