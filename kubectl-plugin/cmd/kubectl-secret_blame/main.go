// kubectl secret-blame: show who changed a Secret, which keys, and when.
//
//	kubectl secret-blame db-creds -n shop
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

	"github.com/example/secret-blame/internal/blame"
	"github.com/example/secret-blame/internal/revision"
)

func main() {
	ns := flag.String("n", "", "namespace (default: current context's)")
	kctx := flag.String("context", "", "kubeconfig context")
	utc := flag.Bool("utc", false, "show times in UTC instead of local time")
	flag.Usage = func() {
		fmt.Fprintln(os.Stderr, "usage: kubectl secret-blame [-n NAMESPACE] [--context CTX] [--utc] SECRET")
		flag.PrintDefaults()
	}
	flag.Parse()
	if flag.NArg() < 1 {
		flag.Usage()
		os.Exit(2)
	}
	secret := flag.Arg(0)
	// Allow flags after the name too ("kubectl secret-blame db-creds -n shop"):
	// the flag package stops at the first non-flag argument.
	if err := flag.CommandLine.Parse(flag.Args()[1:]); err != nil || flag.NArg() != 0 {
		flag.Usage()
		os.Exit(2)
	}

	args := []string{"get", "secretrevisions." + revision.Group, "-o", "json", "-l", selector(secret)}
	if *ns != "" {
		args = append(args, "-n", *ns)
	}
	if *kctx != "" {
		args = append(args, "--context", *kctx)
	}
	cmd := exec.Command("kubectl", args...)
	cmd.Stderr = os.Stderr
	out, err := cmd.Output()
	if err != nil {
		var exitErr *exec.ExitError
		if !errors.As(err, &exitErr) {
			// kubectl itself could not be started (e.g. not on $PATH); its stderr is empty.
			fmt.Fprintln(os.Stderr, "cannot run kubectl:", err)
		}
		os.Exit(1)
	}

	var list blame.List
	if err := json.Unmarshal(out, &list); err != nil {
		fmt.Fprintln(os.Stderr, "cannot parse kubectl output:", err)
		os.Exit(1)
	}
	revs := list.Specs(secret)
	if len(revs) == 0 {
		fmt.Fprintf(os.Stderr, "no recorded changes for secret %q\n", secret)
		os.Exit(0)
	}
	loc := time.Local
	if *utc {
		loc = time.UTC
	}
	blame.Print(os.Stdout, revs, loc)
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
