#!/usr/bin/env bash
# PreToolUse: refuse to modify a Flyway migration that has already been applied.
#
# Flyway stores a checksum per applied script. Editing one makes the stored checksum disagree with
# the file, and this project runs with validate-on-migrate: false, so there is no validation error
# to catch it — existing databases silently never get the change while new ones do. Fix forward.

input=$(cat)

# No jq on this machine, so pull the path out of the raw JSON.
file=$(grep -o '"file_path"[[:space:]]*:[[:space:]]*"[^"]*"' <<<"$input" | head -1 | sed 's/.*:[[:space:]]*"//; s/"$//')
[ -z "$file" ] && exit 0

posix=${file//\\//} # normalise Windows separators

case "$posix" in
  *db/migration/*|*db/dev-migration/*) ;;
  *) exit 0 ;;
esac

name=${posix##*/}
# Only versioned scripts are checksum-frozen; R__ repeatables are re-run by design.
[[ "$name" =~ ^V([0-9]+)__ ]] || exit 0
version="${BASH_REMATCH[1]}"

cd "$CLAUDE_PROJECT_DIR" || exit 0

rel=${posix#*backend/src/main/resources/}
dir="backend/src/main/resources/${rel%/*}"

applied=""
if git ls-tree -r --name-only HEAD -- "$dir/$name" | grep -q .; then
  applied="it is committed in git HEAD"
fi

# Best-effort confirmation against the local database. Its absence proves nothing, so it can only
# add to the git signal, never override it.
if docker exec taskboard-postgres psql -U taskboard -d taskboard -tAc \
     'select version from flyway_schema_history where success' 2>/dev/null |
     tr -d ' \r' | grep -qx "$version"; then
  applied="${applied:+$applied, and }version $version is recorded in flyway_schema_history"
fi

[ -z "$applied" ] && exit 0 # uncommitted and never applied: still yours to edit

next=$(( $(ls "$dir" 2>/dev/null | sed -n 's/^V\([0-9]\{1,\}\)__.*/\1/p' | sort -n | tail -1) + 1 ))

{
  echo "Blocked: $name is an already-applied Flyway migration ($applied)."
  echo
  echo "Editing it would leave existing databases without the change while new ones get it,"
  echo "with no checksum error to catch it (validate-on-migrate is false here)."
  echo
  echo "Fix it forward instead: create $dir/V${next}__<description>.sql with the ALTER/UPDATE"
  echo "that corrects the schema. If this migration genuinely has not run anywhere yet and you"
  echo "intend to rewrite it, say so explicitly and revert it from git first."
} >&2

exit 2
