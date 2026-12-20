#!/usr/bin/env bash
# Sends the sample AdmissionReviews to a locally running instance (profile "local").
set -euo pipefail
URL=${URL:-http://localhost:8080}
cd "$(dirname "$0")"
curl -fsS -X DELETE "$URL/revisions"
for f in 1-create.json 2-update.json 3-rollback.json; do
  echo "→ $f: $(curl -fsS -H 'Content-Type: application/json' --data @"$f" "$URL/record")"
done
echo; echo "Stored revisions:"
curl -fsS "$URL/revisions?namespace=shop"; echo
