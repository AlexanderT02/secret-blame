package blame

import (
	"bytes"
	"strings"
	"testing"
	"time"

	"github.com/example/secret-blame/internal/revision"
)

func rev(ts, user, op string, fps map[string]string, changes ...revision.Change) revision.Revision {
	return revision.Revision{Timestamp: ts, Operation: op, User: revision.User{Username: user},
		Changes: changes, Fingerprints: fps}
}

func change(key string, c revision.ChangeType) revision.Change {
	return revision.Change{Key: key, Change: c}
}

func lines(t *testing.T, out string) []string {
	t.Helper()
	t.Log("\n" + out)
	return strings.Split(strings.TrimSpace(out), "\n")
}

// argocd creates PASSWORD=aaaa and HOST, alice changes PASSWORD to bbbb and
// adds API_KEY, bob changes PASSWORD back to aaaa.
func history() []revision.Revision {
	return []revision.Revision{
		rev("2026-12-01T09:12:00Z", "argocd", "CREATE", map[string]string{"PASSWORD": "aaaa", "HOST": "h"},
			change("HOST", revision.Added), change("PASSWORD", revision.Added)),
		rev("2026-12-20T21:40:00Z", "alice", "UPDATE", map[string]string{"PASSWORD": "bbbb", "HOST": "h", "API_KEY": "k"},
			change("API_KEY", revision.Added), change("PASSWORD", revision.Modified)),
		rev("2026-12-20T22:05:00Z", "bob", "UPDATE", map[string]string{"PASSWORD": "aaaa", "HOST": "h", "API_KEY": "k"},
			change("PASSWORD", revision.Modified)),
	}
}

func TestPrintMarksReverts(t *testing.T) {
	var buf bytes.Buffer
	n := Print(&buf, history(), Options{Loc: time.UTC})
	l := lines(t, buf.String())
	if n != 3 || len(l) != 4 {
		t.Fatalf("want header + 3 lines, got %d", n)
	}
	if !strings.Contains(l[1], "bob") || !strings.Contains(l[1], "~PASSWORD (= 2026-12-01 09:12)") {
		t.Fatalf("newest line should be bob's revert")
	}
	if strings.Contains(l[2], "(=") {
		t.Fatalf("alice's change is not a revert")
	}
}

func TestPrintIgnoresMatchesAcrossKeyRotation(t *testing.T) {
	revs := history()
	revs[2].KeyID = "rotated"
	var buf bytes.Buffer
	Print(&buf, revs, Options{Loc: time.UTC})
	if strings.Contains(buf.String(), "(=") {
		t.Fatalf("same fingerprint under a different key is not a revert:\n%s", buf.String())
	}
}

func TestPrintFiltersByKey(t *testing.T) {
	var buf bytes.Buffer
	n := Print(&buf, history(), Options{Loc: time.UTC, Key: "API_KEY"})
	l := lines(t, buf.String())
	if n != 1 || !strings.Contains(l[1], "alice") || strings.Contains(l[1], "PASSWORD") {
		t.Fatalf("want only alice's line, showing only API_KEY")
	}

	buf.Reset()
	Print(&buf, history(), Options{Loc: time.UTC, Key: "PASSWORD"})
	if !strings.Contains(buf.String(), "~PASSWORD (= 2026-12-01 09:12)") {
		t.Fatalf("revert detection must still work with a key filter")
	}

	buf.Reset()
	if n := Print(&buf, history(), Options{Loc: time.UTC, Key: "NOPE"}); n != 0 || buf.Len() != 0 {
		t.Fatalf("unknown key should print nothing")
	}
}

func TestSummaryNewestFirstPerNamespace(t *testing.T) {
	item := func(ns string, r revision.Revision) Item {
		it := Item{Spec: r}
		it.Metadata.Namespace = ns
		return it
	}
	h := history()
	for i := range h {
		h[i].SecretName = "db-creds"
	}
	api := rev("2026-12-10T08:00:00Z", "carol", "CREATE", nil)
	api.SecretName, api.FieldManager = "api-token", "kubectl-create"
	other := rev("2026-11-01T08:00:00Z", "dave", "CREATE", nil)
	other.SecretName = "db-creds"

	items := []Item{item("shop", h[1]), item("shop", api), item("shop", h[0]), item("shop", h[2]), item("billing", other)}
	var buf bytes.Buffer
	Summary(&buf, items, time.UTC, true)
	l := lines(t, buf.String())

	if len(l) != 4 {
		t.Fatalf("want header + 3 secrets")
	}
	want := [][]string{
		{"shop", "db-creds", "3", "2026-12-20 22:05", "bob", "UPDATE", "-"},
		{"shop", "api-token", "1", "2026-12-10 08:00", "carol", "CREATE", "kubectl-create"},
		{"billing", "db-creds", "1", "2026-11-01 08:00", "dave", "CREATE", "-"},
	}
	for i, w := range want {
		got := strings.Join(strings.Fields(l[i+1]), " ")
		if exp := strings.Join(w, " "); got != exp {
			t.Fatalf("line %d:\n got %q\nwant %q", i+1, got, exp)
		}
	}
}
