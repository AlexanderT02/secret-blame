// kubectl secret-blame: show who changed a Secret, which keys, and when.
//
//	kubectl secret-blame db-creds -n shop                # history of one Secret
//	kubectl secret-blame db-creds -n shop --key PASSWORD # history of one key
//	kubectl secret-blame -n shop                         # overview of all Secrets
//	kubectl secret-blame -A                              # overview, all namespaces
//
// Installed as kubectl-secret_blame on $PATH, kubectl picks it up as
// "kubectl secret-blame". It shells out to kubectl so it reuses your
// kubeconfig, context and auth plugins.
package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"os"
	"os/exec"
	"regexp"
	"time"

	"github.com/AlexanderT02/secret-blame/kubectl-plugin/internal/blame"
	"github.com/AlexanderT02/secret-blame/kubectl-plugin/internal/revision"
)

const usage = `usage:
  kubectl secret-blame [flags] SECRET   history of one Secret
  kubectl secret-blame [flags]          overview of all Secrets in the namespace

flags:`

func main() {
	ns := flag.String("n", "", "namespace (default: current context's)")
	all := flag.Bool("A", false, "overview across all namespaces")
	key := flag.String("key", "", "only show changes to this key")
	kctx := flag.String("context", "", "kubeconfig context")
	utc := flag.Bool("utc", false, "show times in UTC instead of local time")
	flag.Usage = func() {
		fmt.Fprintln(os.Stderr, usage)
		flag.PrintDefaults()
	}
	flag.Parse()
	secret := ""
	if flag.NArg() > 0 {
		secret = flag.Arg(0)
		// Allow flags after the name too ("kubectl secret-blame db-creds -n shop"):
		// the flag package stops at the first non-flag argument.
		if err := flag.CommandLine.Parse(flag.Args()[1:]); err != nil {
			os.Exit(2)
		}
	}
	switch {
	case flag.NArg() > 0:
		fail(2, "expected at most one SECRET")
	case secret == "" && *key != "":
		fail(2, "--key needs a SECRET")
	case secret != "" && *all:
		fail(2, "-A shows an overview and takes no SECRET")
	case *all && *ns != "":
		fail(2, "-A and -n are mutually exclusive")
	}

	opts := blame.Options{Loc: time.Local, Now: time.Now(), Color: colorful(), Key: *key}
	if *utc {
		opts.Loc = time.UTC
	}

	args := []string{"get", "secretrevisions." + revision.Group, "-o", "json"}
	switch {
	case *all:
		args = append(args, "--all-namespaces")
	case *ns != "":
		args = append(args, "-n", *ns)
	}
	if *kctx != "" {
		args = append(args, "--context", *kctx)
	}
	if secret != "" {
		args = append(args, "-l", selector(secret))
	}
	list := fetch(args)

	if secret == "" {
		if len(list.Items) == 0 {
			fail(0, "no recorded changes")
		}
		blame.Summary(os.Stdout, list.Items, *all, opts)
		return
	}

	revs, namespace := list.Revisions(secret)
	if len(revs) == 0 {
		fail(0, fmt.Sprintf("no recorded changes for secret %q", secret))
	}
	if blame.History(os.Stdout, namespace, secret, revs, opts) == 0 {
		fail(0, fmt.Sprintf("no recorded changes for key %q of secret %q", *key, secret))
	}
}

// fetch runs kubectl and parses its JSON output.
func fetch(args []string) blame.List {
	cmd := exec.Command("kubectl", args...)
	cmd.Stderr = os.Stderr
	out, err := cmd.Output()
	if err != nil {
		var exitErr *exec.ExitError
		if errors.As(err, &exitErr) {
			os.Exit(1) // kubectl already explained on stderr
		}
		fail(1, "cannot run kubectl: "+err.Error())
	}
	var list blame.List
	if err := json.Unmarshal(out, &list); err != nil {
		fail(1, "cannot parse kubectl output: "+err.Error())
	}
	return list
}

// colorful reports whether stdout is a terminal that wants colors.
// See https://no-color.org.
func colorful() bool {
	if os.Getenv("NO_COLOR") != "" || os.Getenv("TERM") == "dumb" {
		return false
	}
	fi, err := os.Stdout.Stat()
	return err == nil && fi.Mode()&os.ModeCharDevice != 0
}

func fail(code int, msg string) {
	fmt.Fprintln(os.Stderr, msg)
	os.Exit(code)
}

var labelRe = regexp.MustCompile(`^[A-Za-z0-9]([-A-Za-z0-9_.]*[A-Za-z0-9])?$`)

// selector mirrors how the webhook labels revisions.
func selector(secret string) string {
	if len(secret) <= 63 && labelRe.MatchString(secret) {
		return revision.LabelKey + "=" + secret
	}
	sum := sha256.Sum256([]byte(secret))
	return revision.LabelKey + "-hash=" + hex.EncodeToString(sum[:])[:40]
}
