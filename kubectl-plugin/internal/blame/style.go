package blame

import (
	"fmt"
	"strings"
	"time"
)

// style wraps text in ANSI colors when enabled.
type style bool

func (s style) wrap(code, text string) string {
	if !s || text == "" {
		return text
	}
	return "\x1b[" + code + "m" + text + "\x1b[0m"
}

func (s style) bold(t string) string    { return s.wrap("1", t) }
func (s style) dim(t string) string     { return s.wrap("2", t) }
func (s style) red(t string) string     { return s.wrap("31", t) }
func (s style) green(t string) string   { return s.wrap("32", t) }
func (s style) yellow(t string) string  { return s.wrap("33", t) }
func (s style) magenta(t string) string { return s.wrap("35", t) }
func (s style) cyan(t string) string    { return s.wrap("36", t) }

// pad fills text with spaces up to width runes. Pass plain text, not colored.
func pad(text string, width int) string {
	if n := width - len([]rune(text)); n > 0 {
		return text + strings.Repeat(" ", n)
	}
	return text
}

var verbs = map[string]string{"CREATE": "created", "UPDATE": "updated", "DELETE": "deleted"}

func verb(op string) string {
	if v, ok := verbs[op]; ok {
		return v
	}
	return strings.ToLower(op)
}

// user shortens service accounts: system:serviceaccount:argocd:controller -> sa argocd/controller.
func user(name string) string {
	if rest, ok := strings.CutPrefix(name, "system:serviceaccount:"); ok {
		return "sa " + strings.Replace(rest, ":", "/", 1)
	}
	if name == "" {
		return "unknown"
	}
	return name
}

// tool turns a field manager into the command a person would recognize.
func tool(fieldManager string) string {
	switch fieldManager {
	case "":
		return ""
	case "kubectl":
		return "kubectl apply --server-side"
	case "kubectl-client-side-apply":
		return "kubectl apply"
	}
	if rest, ok := strings.CutPrefix(fieldManager, "kubectl-"); ok {
		return "kubectl " + rest
	}
	return fieldManager
}

func parseTime(ts string) (time.Time, bool) {
	t, err := time.Parse(time.RFC3339, ts)
	return t, err == nil
}

func absTime(ts string, loc *time.Location) string {
	t, ok := parseTime(ts)
	if !ok {
		return ts
	}
	return t.In(loc).Format("2006-01-02 15:04")
}

func ago(ts string, now time.Time) string {
	t, ok := parseTime(ts)
	if !ok {
		return ""
	}
	d := now.Sub(t)
	switch {
	case d < time.Minute:
		return "just now"
	case d < time.Hour:
		return fmt.Sprintf("%dm ago", int(d.Minutes()))
	case d < 24*time.Hour:
		return fmt.Sprintf("%dh ago", int(d.Hours()))
	case d < 30*24*time.Hour:
		return fmt.Sprintf("%dd ago", int(d.Hours()/24))
	case d < 365*24*time.Hour:
		return fmt.Sprintf("%dmo ago", int(d.Hours()/24/30))
	default:
		return fmt.Sprintf("%dy ago", int(d.Hours()/24/365))
	}
}

func plural(n int, word string) string {
	if n == 1 {
		return "1 " + word
	}
	return fmt.Sprintf("%d %ss", n, word)
}
