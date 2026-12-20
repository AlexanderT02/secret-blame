package blame

import (
	"bytes"
	"strings"
	"testing"
	"time"

	"github.com/AlexanderT02/secret-blame/kubectl-plugin/internal/revision"
)

var now = time.Date(2026, 12, 21, 0, 5, 0, 0, time.UTC)

func opts() Options { return Options{Loc: time.UTC, Now: now} }

func rev(ts, user, op, via string, fps map[string]string, changes ...revision.Change) revision.Revision {
	return revision.Revision{SecretName: "db-creds", Timestamp: ts, Operation: op,
		User: revision.User{Username: user}, FieldManager: via, Changes: changes, Fingerprints: fps}
}

func change(key string, c revision.ChangeType) revision.Change {
	return revision.Change{Key: key, Change: c}
}

// argocd creates PASSWORD=aaaa and HOST, alice changes PASSWORD to bbbb and
// adds API_KEY, bob changes PASSWORD back to aaaa.
func history() []revision.Revision {
	return []revision.Revision{
		rev("2026-12-01T09:12:00Z", "system:serviceaccount:argocd:argocd-application-controller", "CREATE", "argocd-controller",
			map[string]string{"PASSWORD": "aaaa", "HOST": "h"},
			change("HOST", revision.Added), change("PASSWORD", revision.Added)),
		rev("2026-12-20T21:40:00Z", "alice@corp.example", "UPDATE", "kubectl-edit",
			map[string]string{"PASSWORD": "bbbb", "HOST": "h", "API_KEY": "k"},
			change("API_KEY", revision.Added), change("PASSWORD", revision.Modified)),
		rev("2026-12-20T22:05:00Z", "bob@corp.example", "UPDATE", "kubectl-client-side-apply",
			map[string]string{"PASSWORD": "aaaa", "HOST": "h", "API_KEY": "k"},
			change("PASSWORD", revision.Modified)),
	}
}

func render(revs []revision.Revision, o Options) (string, int) {
	var buf bytes.Buffer
	n := History(&buf, "shop", "db-creds", revs, o)
	return buf.String(), n
}

func TestHistory(t *testing.T) {
	got, n := render(history(), opts())
	want := `shop/db-creds · 3 revisions

updated  2026-12-20 22:05 (2h ago)  bob@corp.example  via kubectl apply
  ↺ PASSWORD  reverted to the value from 2026-12-01 09:12

updated  2026-12-20 21:40 (2h ago)  alice@corp.example  via kubectl edit
  + API_KEY   added
  ~ PASSWORD  changed

created  2026-12-01 09:12 (19d ago)  sa argocd/argocd-application-controller  via argocd-controller
  + HOST      added
  + PASSWORD  added
`
	if n != 3 || got != want {
		t.Fatalf("got:\n%s\nwant:\n%s", got, want)
	}
}

func TestHistoryIgnoresMatchesAcrossKeyRotation(t *testing.T) {
	revs := history()
	revs[2].KeyID = "rotated"
	if got, _ := render(revs, opts()); strings.Contains(got, "reverted") {
		t.Fatalf("same fingerprint under a different key is not a revert:\n%s", got)
	}
}

func TestHistoryFiltersByKey(t *testing.T) {
	o := opts()
	o.Key = "API_KEY"
	got, n := render(history(), o)
	want := `shop/db-creds · key API_KEY · 1 revision

updated  2026-12-20 21:40 (2h ago)  alice@corp.example  via kubectl edit
  + API_KEY  added
`
	if n != 1 || got != want {
		t.Fatalf("got:\n%s\nwant:\n%s", got, want)
	}

	o.Key = "PASSWORD"
	if got, _ := render(history(), o); !strings.Contains(got, "↺ PASSWORD  reverted to the value from 2026-12-01 09:12") {
		t.Fatalf("revert detection must still work with a key filter:\n%s", got)
	}

	o.Key = "NOPE"
	if got, n := render(history(), o); n != 0 || got != "" {
		t.Fatalf("unknown key should print nothing, got:\n%s", got)
	}
}

func TestHistoryColorsOnlyWhenEnabled(t *testing.T) {
	plain, _ := render(history(), opts())
	if strings.Contains(plain, "\x1b[") {
		t.Fatal("no escape codes without Color")
	}
	o := opts()
	o.Color = true
	if colored, _ := render(history(), o); !strings.Contains(colored, "\x1b[32m+ API_KEY \x1b[0m") {
		t.Fatalf("expected a green added key:\n%q", colored)
	}
}

func TestSummary(t *testing.T) {
	item := func(ns string, r revision.Revision) Item {
		it := Item{Spec: r}
		it.Metadata.Namespace = ns
		return it
	}
	h := history()
	api := rev("2026-12-10T08:00:00Z", "carol@corp.example", "CREATE", "kubectl-create", nil)
	api.SecretName = "api-token"
	old := rev("2025-11-01T08:00:00Z", "dave", "DELETE", "", nil)

	items := []Item{item("shop", h[1]), item("shop", api), item("shop", h[0]), item("shop", h[2]), item("billing", old)}
	var buf bytes.Buffer
	Summary(&buf, items, true, opts())
	want := `all namespaces · 3 secrets with recorded changes

SECRET             REVISIONS   LAST CHANGE       BY                   VIA
shop/db-creds      3           updated 2h ago    bob@corp.example     kubectl apply
shop/api-token     1           created 10d ago   carol@corp.example   kubectl create
billing/db-creds   1           deleted 1y ago    dave                 -
`
	if got := buf.String(); got != want {
		t.Fatalf("got:\n%s\nwant:\n%s", got, want)
	}
}

func TestUserAndTool(t *testing.T) {
	cases := map[string]string{
		user("system:serviceaccount:flux-system:kustomize-controller"): "sa flux-system/kustomize-controller",
		user("system:admin"):              "system:admin",
		tool("kubectl"):                   "kubectl apply --server-side",
		tool("kubectl-client-side-apply"): "kubectl apply",
		tool("kubectl-edit"):              "kubectl edit",
		tool("helm"):                      "helm",
	}
	for got, want := range cases {
		if got != want {
			t.Errorf("got %q, want %q", got, want)
		}
	}
}
