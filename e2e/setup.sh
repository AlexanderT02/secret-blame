#!/bin/sh
# Runs in the "setup" container: prepares the k3s cluster for secret-blame.
set -eu
export KUBECONFIG=/tmp/kubeconfig
sed 's#https://127.0.0.1:6443#https://k3s:6443#' /output/kubeconfig.yaml > "$KUBECONFIG"

kubectl apply -f /deploy/crd.yaml
kubectl wait --for=condition=Established crd/secretrevisions.secretblame.dev --timeout=60s
kubectl apply -f /e2e/k8s.yaml

# Service-account "mount" for the app container (it runs outside the cluster).
kubectl -n secret-blame create token secret-blame --duration=48h > /sa/token
grep certificate-authority-data "$KUBECONFIG" | sed 's/.*: //' | base64 -d > /sa/ca.crt
echo secret-blame > /sa/namespace

CA=$(base64 /tls/ca.crt | tr -d '\n')
sed "s#__CA_BUNDLE__#$CA#" /e2e/webhook-config.yaml | kubectl apply -f -
echo "setup done"
