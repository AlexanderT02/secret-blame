// Package blame renders SecretRevisions for the kubectl plugin.
package blame

import (
	"fmt"
	"io"
	"sort"
	"strings"
	"text/tabwriter"
	"time"

	"github.com/AlexanderT02/secret-blame/kubectl-plugin/internal/revision"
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

// Revisions returns the revisions of one Secret, oldest first, and its namespace.
func (l List) Revisions(secret string) ([]revision.Revision, string) {
	var out []revision.Revision
	ns := ""
	for _, it := range l.Items {
		if it.Spec.SecretName == secret {
			out = append(out, it.Spec)
			ns = it.Metadata.Namespace
		}
	}
	sortOldestFirst(out)
	return out, ns
}

// Options control rendering.
type Options struct {
	Loc   *time.Location
	Now   time.Time
	Color bool
	Key   string // History: only show changes to this key
}

// History writes the changes of one Secret, newest first, one block per
// revision. A key whose new value matches one it had earlier (not just the
// one before) is shown as reverted. Fingerprints are only compared within
// the same HMAC key ID, so a key rotation cannot fake a revert.
//
// It returns the number of revisions shown.
func History(w io.Writer, namespace, secret string, revs []revision.Revision, opts Options) int {
	s := style(opts.Color)
	firstSeen := map[string]string{} // key/keyID/fingerprint -> timestamp
	var blocks []string

	for _, r := range revs {
		var lines []string
		width := 0
		for _, c := range r.Changes {
			if opts.Key == "" || c.Key == opts.Key {
				width = max(width, len(c.Key))
			}
		}
		for _, c := range r.Changes {
			if opts.Key != "" && c.Key != opts.Key {
				continue
			}
			key := pad(c.Key, width)
			switch c.Change {
			case revision.Added:
				lines = append(lines, s.green("+ "+key)+"  added")
			case revision.Removed:
				lines = append(lines, s.red("- "+key)+"  removed")
			default:
				if ts, ok := firstSeen[c.Key+"/"+r.KeyID+"/"+r.Fingerprints[c.Key]]; ok {
					lines = append(lines, s.magenta("↺ "+key)+"  reverted to the value from "+absTime(ts, opts.Loc))
				} else {
					lines = append(lines, s.yellow("~ "+key)+"  changed")
				}
			}
		}
		if r.TypeChanged && opts.Key == "" {
			lines = append(lines, s.yellow("! type")+"  changed")
		}
		// Remember every value, also of keys that are filtered out or unchanged here.
		for k, fp := range r.Fingerprints {
			id := k + "/" + r.KeyID + "/" + fp
			if _, ok := firstSeen[id]; !ok {
				firstSeen[id] = r.Timestamp
			}
		}
		if len(lines) == 0 && opts.Key != "" {
			continue
		}

		head := s.bold(pad(verb(r.Operation), 7)) + "  " +
			absTime(r.Timestamp, opts.Loc) + " " + s.dim("("+ago(r.Timestamp, opts.Now)+")") + "  " +
			s.cyan(user(r.User.Username))
		if t := tool(r.FieldManager); t != "" {
			head += s.dim("  via ") + t
		}
		blocks = append(blocks, head+"\n  "+strings.Join(lines, "\n  "))
	}

	if len(blocks) == 0 {
		return 0
	}
	title := s.bold(qualified(namespace, secret))
	if opts.Key != "" {
		title += s.dim(" · key ") + s.bold(opts.Key)
	}
	fmt.Fprintln(w, title+s.dim(" · "+plural(len(blocks), "revision")))
	for i := len(blocks) - 1; i >= 0; i-- {
		fmt.Fprintln(w)
		fmt.Fprintln(w, blocks[i])
	}
	return len(blocks)
}

// Summary writes one line per Secret, most recently changed first: how often
// it changed, and when, by whom and how it last changed. With allNamespaces
// the Secrets are shown as namespace/name.
func Summary(w io.Writer, items []Item, allNamespaces bool, opts Options) {
	s := style(opts.Color)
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

	scope := "all namespaces"
	if !allNamespaces && len(rows) > 0 {
		scope = rows[0].key.ns
	}
	fmt.Fprintln(w, s.bold(scope)+s.dim(" · "+plural(len(rows), "secret")+" with recorded changes"))
	fmt.Fprintln(w)

	// No colors inside the table: escape codes would throw off tabwriter's widths.
	tw := tabwriter.NewWriter(w, 0, 4, 3, ' ', 0)
	fmt.Fprintln(tw, "SECRET\tREVISIONS\tLAST CHANGE\tBY\tVIA")
	for _, r := range rows {
		name := r.key.name
		if allNamespaces {
			name = r.key.ns + "/" + name
		}
		via := tool(r.last.FieldManager)
		if via == "" {
			via = "-"
		}
		fmt.Fprintf(tw, "%s\t%d\t%s %s\t%s\t%s\n", name, r.count, verb(r.last.Operation),
			ago(r.last.Timestamp, opts.Now), user(r.last.User.Username), via)
	}
	tw.Flush()
}

func qualified(namespace, secret string) string {
	if namespace == "" {
		return secret
	}
	return namespace + "/" + secret
}

func sortOldestFirst(revs []revision.Revision) {
	sort.SliceStable(revs, func(i, j int) bool { return revs[i].Timestamp < revs[j].Timestamp })
}
