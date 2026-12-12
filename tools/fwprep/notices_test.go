// SPDX-License-Identifier: GPL-3.0-or-later

package main

import (
	"bytes"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/blacktop/go-plist"
)

func TestDeliveredNotice(t *testing.T) {
	const folder = "AA234567-0123-4567-89AB-123456789012"
	const bundle = "org.example.local"
	dir := t.TempDir()
	if err := os.Mkdir(filepath.Join(dir, folder), 0700); err != nil {
		t.Fatal(err)
	}
	root, err := os.OpenRoot(dir)
	if err != nil {
		t.Fatal(err)
	}
	defer root.Close()
	// Synthetic keyed archive, including null and out-of-range references.
	u := func(i int) plist.UID { return plist.UID(i) }
	data := map[string]any{
		"$archiver": "NSKeyedArchiver",
		"$top":      map[string]any{"root": u(1)},
		"$objects": []any{"$null", map[string]any{"NS.objects": []any{u(2), u(0), u(900)}},
			map[string]any{"NS.keys": []any{u(3), u(4), u(5)}, "NS.objects": []any{u(6), u(7), u(8)}},
			"AppNotificationIdentifier", "ShouldPresentAlert", "AppNotificationMessage", "sample-id", true, "content-only"},
	}
	buf, err := plist.Marshal(data, plist.BinaryFormat)
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, folder, "DeliveredNotifications.plist"), buf, 0600); err != nil {
		t.Fatal(err)
	}
	var got bytes.Buffer
	err = writeNotices(root, map[string]any{bundle: folder, "x\nextra": folder, "org.malformed": "../" + folder}, &got)
	parts := strings.Fields(got.String())
	if err != nil || len(parts) != 2 || parts[0] != bundle || len(parts[1]) != 32 ||
		strings.Contains(got.String(), "content-only") || strings.Contains(got.String(), "sample-id") {
		t.Fatalf("unexpected result %q %v", got.String(), err)
	}
}

func TestNoticeKeys(t *testing.T) {
	fields := map[string]any{"ShouldPresentAlert": true, "AppNotificationIdentifier": "id"}
	key := noticeKey("org.example.one", fields)
	if key == "" || key != noticeKey("org.example.one", fields) || key == noticeKey("org.example.two", fields) {
		t.Fatal("expected a stable key scoped to one app")
	}
	fields["AppNotificationIdentifier"] = "new"
	if key == noticeKey("org.example.one", fields) {
		t.Fatal("new notification kept the old key")
	}
}

func TestNoticePrivacy(t *testing.T) {
	for _, filter := range []map[string]any{
		{"ShouldPresentAlert": false}, {"ScreenCaptureProhibited": true}, {"ContainsOneTimePasscode": true},
		{"EventBehavior": map[string]any{"interruptionSuppression": uint64(1)}}, {"AppNotificationIdentifier": ""},
	} {
		row := map[string]any{"ShouldPresentAlert": true, "AppNotificationIdentifier": "fixture"}
		for k, v := range filter {
			row[k] = v
		}
		if noticeKey("org.example.local", row) != "" {
			t.Errorf("not filtered: %v", filter)
		}
	}
}
