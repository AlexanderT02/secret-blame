// Package blame renders a Secret's revision history for the kubectl plugin.
package blame

import (
	"fmt"
	"io"
	"sort"
	"strings"
	"text/tabwriter"
	"time"

	"github.com/example/secret-blame/internal/revision"
)

// List is the shape of `kubectl get secretrevisions -o json`.
type List struct {
	Items []struct {
		Spec revision.Revision `json:"spec"`
	} `json:"items"`
}

// Specs returns the revisions of one Secret, oldest first.
func (l List) Specs(secret string) []revision.Revision {
	var out []revision.Revision
	for _, it := range l.Items {
		if it.Spec.SecretName == secret {
			out = append(out, it.Spec)
		}
	}
	sort.SliceStable(out, func(i, j int) bool { return out[i].Timestamp < out[j].Timestamp })
	return out
}

// Print writes one line per revision, newest first. A key whose new value
// matches one it had earlier (not just the one before) is marked as a
// revert, e.g. "~PASSWORD (= 2026-12-01 09:12)". Fingerprints are only
// compared within the same HMAC key ID, so a key rotation cannot fake one.
func Print(w io.Writer, revs []revision.Revision, loc *time.Location) {
	type seenAt struct{ ts string }
	history := map[string]map[string]seenAt{} // key -> keyID/fingerprint -> first seen
	lines := make([][]string, 0, len(revs))

	for _, r := range revs {
		var parts []string
		for _, c := range r.Changes {
			sym := map[revision.ChangeType]string{
				revision.Added: "+", revision.Removed: "-", revision.Modified: "~",
			}[c.Change]
			p := sym + c.Key
			if fp, ok := r.Fingerprints[c.Key]; ok && c.Change != revision.Removed {
				if prev, ok := history[c.Key][r.KeyID+"/"+fp]; ok {
					p += " (= " + fmtTime(prev.ts, loc) + ")"
				}
			}
			parts = append(parts, p)
		}
		if r.TypeChanged {
			parts = append(parts, "type")
		}
		for k, fp := range r.Fingerprints {
			if history[k] == nil {
				history[k] = map[string]seenAt{}
			}
			if _, ok := history[k][r.KeyID+"/"+fp]; !ok {
				history[k][r.KeyID+"/"+fp] = seenAt{r.Timestamp}
			}
		}
		via := r.FieldManager
		if via == "" {
			via = "-"
		}
		lines = append(lines, []string{
			fmtTime(r.Timestamp, loc), r.User.Username, r.Operation, strings.Join(parts, "  "), via,
		})
	}

	tw := tabwriter.NewWriter(w, 0, 4, 2, ' ', 0)
	fmt.Fprintln(tw, "TIME\tUSER\tOP\tCHANGES\tVIA")
	for i := len(lines) - 1; i >= 0; i-- {
		fmt.Fprintln(tw, strings.Join(lines[i], "\t"))
	}
	tw.Flush()
}

func fmtTime(ts string, loc *time.Location) string {
	t, err := time.Parse(time.RFC3339, ts)
	if err != nil {
		return ts
	}
	return t.In(loc).Format("2006-01-02 15:04")
}
