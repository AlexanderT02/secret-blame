package blame

import (
	"bytes"
	"strings"
	"testing"
	"time"

	"github.com/example/secret-blame/internal/revision"
)

func TestPrintMarksReverts(t *testing.T) {
	revs := []revision.Revision{
		{Timestamp: "2026-12-01T09:12:00Z", Operation: "CREATE", User: revision.User{Username: "argocd"},
			Changes: []revision.Change{{Key: "PASSWORD", Change: revision.Added}}, Fingerprints: map[string]string{"PASSWORD": "aaaa"}},
		{Timestamp: "2026-12-20T21:40:00Z", Operation: "UPDATE", User: revision.User{Username: "alice"}, FieldManager: "kubectl-edit",
			Changes: []revision.Change{{Key: "PASSWORD", Change: revision.Modified}}, Fingerprints: map[string]string{"PASSWORD": "bbbb"}},
		{Timestamp: "2026-12-20T22:05:00Z", Operation: "UPDATE", User: revision.User{Username: "bob"},
			Changes: []revision.Change{{Key: "PASSWORD", Change: revision.Modified}}, Fingerprints: map[string]string{"PASSWORD": "aaaa"}},
	}
	var buf bytes.Buffer
	Print(&buf, revs, time.UTC)
	out := buf.String()
	lines := strings.Split(strings.TrimSpace(out), "\n")
	if len(lines) != 4 {
		t.Fatalf("want header + 3 lines:\n%s", out)
	}
	if !strings.Contains(lines[1], "bob") || !strings.Contains(lines[1], "~PASSWORD (= 2026-12-01 09:12)") {
		t.Fatalf("newest line should be bob's revert:\n%s", out)
	}
	if strings.Contains(lines[2], "(=") {
		t.Fatalf("alice's change is not a revert:\n%s", out)
	}
	t.Log("\n" + out)
}

func TestPrintIgnoresMatchesAcrossKeyRotation(t *testing.T) {
	revs := []revision.Revision{
		{Timestamp: "2026-12-01T09:12:00Z", Operation: "CREATE", User: revision.User{Username: "argocd"}, KeyID: "old",
			Changes: []revision.Change{{Key: "PASSWORD", Change: revision.Added}}, Fingerprints: map[string]string{"PASSWORD": "aaaa"}},
		{Timestamp: "2026-12-20T21:40:00Z", Operation: "UPDATE", User: revision.User{Username: "alice"}, KeyID: "new",
			Changes: []revision.Change{{Key: "PASSWORD", Change: revision.Modified}}, Fingerprints: map[string]string{"PASSWORD": "aaaa"}},
	}
	var buf bytes.Buffer
	Print(&buf, revs, time.UTC)
	if strings.Contains(buf.String(), "(=") {
		t.Fatalf("same fingerprint under a different key is not a revert:\n%s", buf.String())
	}
}
