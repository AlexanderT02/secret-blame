// Package revision defines the SecretRevision spec written by the webhook
// (see deploy/crd.yaml). It holds metadata and keyed fingerprints only,
// never a secret value.
package revision

const (
	Group    = "secretblame.dev"
	LabelKey = Group + "/secret"
)

type ChangeType string

const (
	Added    ChangeType = "added"
	Removed  ChangeType = "removed"
	Modified ChangeType = "modified"
)

type Change struct {
	Key    string     `json:"key"`
	Change ChangeType `json:"change"`
}

type User struct {
	Username string   `json:"username"`
	Groups   []string `json:"groups,omitempty"`
}

type Revision struct {
	SecretName   string            `json:"secretName"`
	Operation    string            `json:"operation"`
	User         User              `json:"user"`
	FieldManager string            `json:"fieldManager,omitempty"`
	Timestamp    string            `json:"timestamp"`
	TypeChanged  bool              `json:"typeChanged,omitempty"`
	Changes      []Change          `json:"changes"`
	Fingerprints map[string]string `json:"fingerprints"`
	KeyID        string            `json:"keyId,omitempty"`
	RequestUID   string            `json:"requestUID"`
}
