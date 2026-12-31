#!/usr/bin/env bash
# Stop: run the backend test suite before the agent finishes.

input=$(cat)

# No jq on this machine, so match the flag in the raw JSON. Already sent back once means the turn
# should be allowed to end rather than loop on a failure Claude cannot fix.
grep -q '"stop_hook_active"[[:space:]]*:[[:space:]]*true' <<<"$input" && exit 0

cd "$CLAUDE_PROJECT_DIR" || exit 0

backend_changed=$(git status --porcelain -- backend/src backend/pom.xml)
frontend_changed=$(git status --porcelain -- frontend/src frontend/package.json frontend/eslint.config.js)

# Nothing touched in this turn, such as a question about the code or a README edit.
[ -z "$backend_changed" ] && [ -z "$frontend_changed" ] && exit 0

if [ -n "$backend_changed" ]; then
  # pom.xml targets release 25; the ambient JAVA_HOME is older, which would fail for the wrong
  # reason. Prefer the first JDK 25+ that is actually installed.
  if ! grep -q '^JAVA_VERSION="2[5-9]' "$JAVA_HOME/release" 2>/dev/null; then
    for jdk in "$HOME"/.jdks/*/; do
      if grep -q '^JAVA_VERSION="2[5-9]' "$jdk/release" 2>/dev/null; then
        export JAVA_HOME="${jdk%/}"
        break
      fi
    done
  fi

  if ! grep -q '^JAVA_VERSION="2[5-9]' "$JAVA_HOME/release" 2>/dev/null; then
    echo "No JDK 25+ found, so the backend suite could not be verified. Install one or point JAVA_HOME at it." >&2
    exit 2
  fi

  if ! out=$(cd backend && ./mvnw -o -q test 2>&1); then
    echo "Backend tests failed. Fix the failures in production code before finishing." >&2
    echo "Do not edit or disable existing tests to get green." >&2
    echo "$out" | tail -60 >&2
    exit 2
  fi

  # Both Testcontainers tests are @Testcontainers(disabledWithoutDocker = true), so without a
  # daemon they are skipped and the suite still reports success. Say so, rather than letting a
  # partial pass read as a full one.
  if ! docker info >/dev/null 2>&1; then
    echo "Note: Docker is not running, so OutboxDeliveryIntegrationTest and" >&2
    echo "CardMovePositionConcurrencyTest were skipped, not run. The Flyway migrations," >&2
    echo "JSONB metadata column, FOR UPDATE SKIP LOCKED and ON DELETE CASCADE are unverified." >&2
  fi
fi

if [ -n "$frontend_changed" ]; then
  if ! out=$(cd frontend && npm run lint 2>&1); then
    echo "Frontend lint failed. Fix the code before finishing." >&2
    echo "Do not relax lint rules or add eslint-disable comments to get green." >&2
    echo "$out" | tail -40 >&2
    exit 2
  fi
  if ! out=$(cd frontend && npm run build 2>&1); then
    echo "Frontend build (tsc) failed. Fix the type errors before finishing." >&2
    echo "$out" | tail -40 >&2
    exit 2
  fi
fi

exit 0
