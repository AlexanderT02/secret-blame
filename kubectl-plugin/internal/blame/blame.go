// Package blame renders SecretRevisions for the kubectl plugin.
package blame

import (
	"fmt"
	"io"
	"sort"
	"strconv"
	"strings"
	"text/tabwriter"
	"time"

	"github.com/example/secret-blame/internal/revision"
)

// List is the shape of `kubectl get secretrevisions -o json`.
type List struct {
	Items []Item `json:"items"`
}

type Item struct {
	Metadata struct {
		Namespace string `json:"namespace"`
	} `json:"metadata"`
	Spec revision.Revision `json:"spec"`
}

// Specs returns the revisions of one Secret, oldest first.
func (l List) Specs(secret string) []revision.Revision {
	var out []revision.Revision
	for _, it := range l.Items {
		if it.Spec.SecretName == secret {
			out = append(out, it.Spec)
		}
	}
	sortOldestFirst(out)
	return out
}

// Options control how a history is printed.
type Options struct {
	Loc *time.Location
	Key string // if set, only revisions that change this key are shown
}

var symbols = map[revision.ChangeType]string{
	revision.Added: "+", revision.Removed: "-", revision.Modified: "~",
}

// Print writes one line per revision, newest first. A key whose new value
// matches one it had earlier (not just the one before) is marked as a
// revert, e.g. "~PASSWORD (= 2026-12-01 09:12)". Fingerprints are only
// compared within the same HMAC key ID, so a key rotation cannot fake one.
//
// It returns the number of lines printed.
func Print(w io.Writer, revs []revision.Revision, opts Options) int {
	firstSeen := map[string]string{} // key + "/" + keyID + "/" + fingerprint -> timestamp
	var lines [][]string

	for _, r := range revs {
		var parts []string
		for _, c := range r.Changes {
			if opts.Key != "" && c.Key != opts.Key {
				continue
			}
			p := symbols[c.Change] + c.Key
			if fp, ok := r.Fingerprints[c.Key]; ok && c.Change != revision.Removed {
				if ts, ok := firstSeen[c.Key+"/"+r.KeyID+"/"+fp]; ok {
					p += " (= " + fmtTime(ts, opts.Loc) + ")"
				}
			}
			parts = append(parts, p)
		}
		if r.TypeChanged && opts.Key == "" {
			parts = append(parts, "type")
		}
		// Remember every value, also of keys filtered out or unchanged here.
		for k, fp := range r.Fingerprints {
			id := k + "/" + r.KeyID + "/" + fp
			if _, ok := firstSeen[id]; !ok {
				firstSeen[id] = r.Timestamp
			}
		}
		if len(parts) == 0 && opts.Key != "" {
			continue
		}
		lines = append(lines, []string{
			fmtTime(r.Timestamp, opts.Loc), r.User.Username, r.Operation, strings.Join(parts, "  "), dash(r.FieldManager),
		})
	}

	if len(lines) == 0 {
		return 0
	}
	tw := tabwriter.NewWriter(w, 0, 4, 2, ' ', 0)
	fmt.Fprintln(tw, "TIME\tUSER\tOP\tCHANGES\tVIA")
	for i := len(lines) - 1; i >= 0; i-- {
		fmt.Fprintln(tw, strings.Join(lines[i], "\t"))
	}
	tw.Flush()
	return len(lines)
}

// Summary writes one line per Secret, most recently changed first: how often
// it changed, and when, by whom and how it last changed. With allNamespaces
// a NAMESPACE column is added.
func Summary(w io.Writer, items []Item, loc *time.Location, allNamespaces bool) {
	type secretKey struct{ ns, name string }
	bySecret := map[secretKey][]revision.Revision{}
	for _, it := range items {
		k := secretKey{it.Metadata.Namespace, it.Spec.SecretName}
		bySecret[k] = append(bySecret[k], it.Spec)
	}

	type row struct {
		key   secretKey
		count int
		last  revision.Revision
	}
	rows := make([]row, 0, len(bySecret))
	for k, revs := range bySecret {
		sortOldestFirst(revs)
		rows = append(rows, row{k, len(revs), revs[len(revs)-1]})
	}
	sort.Slice(rows, func(i, j int) bool {
		if rows[i].last.Timestamp != rows[j].last.Timestamp {
			return rows[i].last.Timestamp > rows[j].last.Timestamp
		}
		return rows[i].key.ns+"/"+rows[i].key.name < rows[j].key.ns+"/"+rows[j].key.name
	})

	tw := tabwriter.NewWriter(w, 0, 4, 2, ' ', 0)
	header := "SECRET\tREVISIONS\tLAST CHANGE\tUSER\tOP\tVIA"
	if allNamespaces {
		header = "NAMESPACE\t" + header
	}
	fmt.Fprintln(tw, header)
	for _, r := range rows {
		cols := []string{
			r.key.name, strconv.Itoa(r.count), fmtTime(r.last.Timestamp, loc),
			r.last.User.Username, r.last.Operation, dash(r.last.FieldManager),
		}
		if allNamespaces {
			cols = append([]string{r.key.ns}, cols...)
		}
		fmt.Fprintln(tw, strings.Join(cols, "\t"))
	}
	tw.Flush()
}

func sortOldestFirst(revs []revision.Revision) {
	sort.SliceStable(revs, func(i, j int) bool { return revs[i].Timestamp < revs[j].Timestamp })
}

func dash(s string) string {
	if s == "" {
		return "-"
	}
	return s
}

func fmtTime(ts string, loc *time.Location) string {
	t, err := time.Parse(time.RFC3339, ts)
	if err != nil {
		return ts
	}
	return t.In(loc).Format("2006-01-02 15:04")
}
