#!/usr/bin/env bash
# Downloads the signed APKs that CI built and tested for a commit on main.
#
#   scripts/tested-apks.sh COMMIT FOLDER
#
# Waits while that run is still going, and fails unless all of it passed. Needs
# gh, signed in or with GH_TOKEN.
set -euo pipefail

commit="${1:?usage: tested-apks.sh COMMIT FOLDER}"
folder="${2:?usage: tested-apks.sh COMMIT FOLDER}"

for _ in $(seq 120); do
  # Empty until GitHub has created the run.
  read -r run status conclusion < <(gh run list --workflow build.yml --branch main --event push \
    --commit "$commit" --limit 1 --json databaseId,status,conclusion \
    --jq '.[0] // empty | "\(.databaseId) \(.status) \(.conclusion)"') || true
  if [ "${status:-}" = completed ]; then
    if [ "$conclusion" != success ]; then
      echo "Run $run of $commit ended with: $conclusion" >&2
      exit 1
    fi
    gh run download "$run" --name android --dir "$folder"
    ls -l "$folder"
    exit 0
  fi
  echo "Run ${run:-(none yet)}: ${status:-waiting}"
  sleep 20
done
echo "No finished run on main for $commit" >&2
exit 1
