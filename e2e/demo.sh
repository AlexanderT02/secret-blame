#!/bin/sh
# Makes real Secret changes through kubectl and checks the recorded SecretRevisions.
# Runs inside the k3s container: docker compose -f e2e/compose.yaml exec k3s sh /e2e/demo.sh
set -eu
export PATH=/plugin:$PATH

run() { echo "\$ kubectl $*"; kubectl "$@"; }

kubectl delete ns shop --ignore-not-found --wait >/dev/null
run create ns shop
run -n shop create secret generic db-creds --from-literal=HOST=db.shop --from-literal=PASSWORD=a
sleep 1
run -n shop patch secret db-creds -p '{"stringData":{"PASSWORD":"b","API_KEY":"xyz"}}'
sleep 1
run -n shop patch secret db-creds -p '{"stringData":{"PASSWORD":"a"}}'                       # rollback
run -n shop label secret db-creds team=shop                                                # no revision
run -n shop patch secret db-creds --dry-run=server -p '{"stringData":{"PASSWORD":"zzz"}}'  # no revision
run -n shop create secret generic api-token --from-literal=TOKEN=t

for args in "db-creds -n shop" "db-creds -n shop --key API_KEY" "-n shop"; do
  echo
  echo "\$ kubectl secret-blame $args"
  kubectl secret-blame $args
done

count=$(kubectl -n shop get srev -l secretblame.dev/secret=db-creds -o name | wc -l)
echo
if [ "$count" -eq 3 ]; then
  echo "PASS: 3 revisions (CREATE, UPDATE, rollback)"
else
  echo "FAIL: expected 3 revisions, got $count"
  exit 1
fi
