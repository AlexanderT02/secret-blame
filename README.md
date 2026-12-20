# secret-blame

[![CI](https://github.com/AlexanderT02/secret-blame/actions/workflows/ci.yml/badge.svg)](https://github.com/AlexanderT02/secret-blame/actions/workflows/ci.yml)

`git blame` for Kubernetes Secrets: who changed which key, when, and with which tool — without storing a single secret value.

```
$ kubectl secret-blame db-creds -n shop
shop/db-creds · 3 revisions

updated  2026-12-20 22:05 (2h ago)  bob@corp.example  via kubectl apply
  ↺ PASSWORD  reverted to the value from 2026-12-01 09:12

updated  2026-12-20 21:40 (2h ago)  alice@corp.example  via kubectl edit
  + API_KEY   added
  ~ PASSWORD  changed

created  2026-12-01 09:12 (19d ago)  sa argocd/argocd-application-controller  via argocd-controller
  + HOST      added
  + PASSWORD  added
```

`↺ reverted` means the key is back to the exact value it had at that time — a rollback.

## Usage

```
kubectl secret-blame db-creds -n shop                  # history of one Secret
kubectl secret-blame db-creds -n shop --key PASSWORD   # history of one key
kubectl secret-blame -n shop                           # overview of all Secrets in a namespace
kubectl secret-blame -A                                # overview across all namespaces
```

The overview lists every Secret with recorded changes, most recently changed first:

```
$ kubectl secret-blame -n shop
shop · 2 secrets with recorded changes

SECRET      REVISIONS   LAST CHANGE       BY                   VIA
db-creds    3           updated 2h ago    bob@corp.example     kubectl apply
api-token   1           created 10d ago   carol@corp.example   kubectl create
```

Flags: `-n NAMESPACE`, `-A`, `--key KEY`, `--context CTX`, `--utc`. Rollbacks are detected across the full history, also with `--key`.

Output is colored on a terminal and plain when piped; set `NO_COLOR=1` to turn colors off.

## How it works

1. A **validating admission webhook** (Spring Boot 4, Java 25) receives every CREATE/UPDATE/DELETE of a Secret.
2. It fingerprints each key as `HMAC-SHA256(clusterKey, value)` (first 16 hex chars) and diffs old vs. new.
3. The result is stored as a `SecretRevision` custom resource (`srev`) in the Secret's namespace.
4. The **kubectl plugin** (Go) lists the revisions of a Secret and renders the blame table.

Dry runs and metadata-only updates (labels, annotations) produce no revision.

## Project layout

```
src/main/java/dev/secretblame/
├── admission/AdmissionReview.java    admission.k8s.io/v1 records (only the fields we need)
├── fingerprint/                      per-key HMAC and diff (plain Java, no Spring)
├── recorder/
│   ├── RecordController.java         POST /record, always answers allowed: true
│   ├── RevisionRecorder.java         builds the SecretRevision, skips dry runs and no-ops
│   ├── SecretRevision.java           CRD spec
│   └── RevisionStore.java            storage interface
├── kube/KubeRevisionStore.java       JDK HttpClient + service account, no Kubernetes client library
├── retention/                        deletes old revisions (policy + scheduled job)
├── local/                            in-memory store for the "local" profile
└── config/                           beans and properties (SECRETBLAME_HMAC_KEY)
kubectl-plugin/                       Go, read-only client: renders the blame table (single static binary, no JVM)
deploy/                               CRD, RBAC, Deployment, webhook config (cert-manager)
e2e/                                  Docker Compose end-to-end setup (k3s)
samples/                              AdmissionReview requests for the "local" profile
```

## Design decisions

- **Admission webhook, not a controller.** Only the admission request carries the real user (`userInfo`). A watch only sees `managedFields`, i.e. *which tool*, not *who*.
- **Fingerprints, never values.** HMAC with a cluster-specific key, so short passwords cannot be brute-forced from the history.
- **Never blocks.** `failurePolicy: Ignore`; storage errors are logged, the Secret change goes through.
- **Virtual threads.** Each request blocks on the API server, which is exactly what virtual threads are for.
- **TLS via SSL bundle with `reload-on-update`.** cert-manager rotates the certificate without a restart.
- **Probes and metrics on a separate plain-HTTP port (8081)**, not exposed through the Service.
- **Jackson 3** (Boot 4 default): mappers in `tools.jackson.*`, annotations still in `com.fasterxml.jackson.annotation`.

## Build

```bash
mvn test
mvn package                            # JVM jar
mvn -Pnative native:compile            # GraalVM native image (needs GraalVM 25)
mvn -Pnative spring-boot:build-image   # native container image via Buildpacks

cd kubectl-plugin && go test ./...
```

## Run locally (no cluster)

The `local` profile serves plain HTTP on port 8080, uses a fixed development HMAC key and keeps revisions in memory.

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=local
bash samples/run.sh                    # sends CREATE → UPDATE → rollback
curl localhost:8080/revisions          # what would have been stored
```

Without a local JDK 25:

```bash
docker run --rm -it -p 8080:8080 -v "$PWD:/src" -w /src maven:3-eclipse-temurin-25 \
  mvn spring-boot:run -Dspring-boot.run.profiles=local
```

## End-to-end test (Docker Compose)

A real cluster (k3s), the app built from the Dockerfile and the kubectl plugin — no kind, no cert-manager. The stack generates its own certificates and webhook configuration.

```bash
docker compose -f e2e/compose.yaml up -d --build --wait
docker compose -f e2e/compose.yaml exec k3s sh /e2e/demo.sh
docker compose -f e2e/compose.yaml exec k3s kubectl secret-blame db-creds -n shop
docker compose -f e2e/compose.yaml down -v
```

`demo.sh` creates a Secret, updates it, rolls it back, adds a label and runs a dry run, shows the history, a key filter and the namespace overview, then checks that exactly three revisions were recorded for the Secret.

Notes:
- k3s is pinned to v1.33, the last line that still runs on cgroup v1 (Docker Desktop on WSL2 by default).
- In Git Bash, prefix `exec` commands with `MSYS_NO_PATHCONV=1` so `/e2e/demo.sh` is not rewritten to a Windows path.

## Configuration

| Environment variable | Default | Meaning |
|---|---|---|
| `SECRETBLAME_HMAC_KEY` | — (required) | Key for value fingerprints, at least 32 bytes |
| `SECRETBLAME_RETENTION_ENABLED` | `true` | Delete old revisions periodically |
| `SECRETBLAME_RETENTION_KEEP` | `100` | Revisions kept per Secret |
| `SECRETBLAME_RETENTION_MAX_AGE` | `365d` | Revisions older than this are deleted |
| `SECRETBLAME_RETENTION_INTERVAL` | `1h` | Time between retention runs |

Retention always keeps the newest revision of every Secret, so no Secret loses its entire history.

**Rotating the HMAC key** is safe: each revision stores a key ID, and rollbacks are only detected between revisions with the same key ID.

## Metrics

Prometheus metrics at `:8081/actuator/prometheus` (the deployment carries the usual `prometheus.io/*` annotations).

| Metric | Meaning |
|---|---|
| `secretblame_revisions_recorded_total{operation}` | Revisions stored |
| `secretblame_revisions_skipped_total{reason}` | Requests without a revision (`dry_run`, `no_change`) |
| `secretblame_revisions_failed_total{operation}` | Revisions lost because storing failed |
| `secretblame_store_latency_seconds` | Time to store a revision |
| `secretblame_retention_deleted_total` | Revisions deleted by retention |
| `secretblame_retention_failed_total` | Failed retention calls |

Because the webhook never blocks (`failurePolicy: Ignore`), lost history is silent. Alert on it:

```yaml
- alert: SecretBlameRecordingFailed
  expr: increase(secretblame_revisions_failed_total[15m]) > 0
```

## Install

Requires [cert-manager](https://cert-manager.io).

```bash
kubectl apply -f deploy/crd.yaml
kubectl create namespace secret-blame
kubectl -n secret-blame create secret generic secret-blame-hmac \
  --from-literal=key="$(openssl rand -hex 32)"

docker build -t ghcr.io/<you>/secret-blame:dev . && docker push ghcr.io/<you>/secret-blame:dev
# set the image in deploy/webhook.yaml, then:
kubectl apply -f deploy/webhook.yaml

go install github.com/AlexanderT02/secret-blame/kubectl-plugin/cmd/kubectl-secret_blame@latest
kubectl secret-blame <secret> -n <namespace>
```

Without the plugin: `kubectl get srev -n <namespace>`.

## Known limitations

1. **Validated is not persisted.** The webhook sees the *intended* change. If a later webhook rejects the request, the revision still exists.
2. **History outlives the Secret** (intentional: no owner reference).
3. **No value rollback.** That would need encrypted values (KMS envelope) in a separate, tightly restricted store.
