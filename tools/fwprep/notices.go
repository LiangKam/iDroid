// SPDX-License-Identifier: GPL-3.0-or-later

package main

import (
	"crypto/sha256"
	"errors"
	"fmt"
	"io"
	"os"
	"regexp"

	"github.com/blacktop/go-plist"
)

// iOS 27.2.1 UserNotifications stores one keyed archive per app. Follow only
// the collection references. No classes are instantiated or actions executed.
type noticeArchive []any

func (a noticeArchive) get(ref any) any {
	id, ok := ref.(plist.UID)
	if !ok || id == 0 || uint64(id) >= uint64(len(a)) {
		return nil
	}
	return a[id]
}

func (a noticeArchive) fields(obj any) map[string]any {
	dict, _ := obj.(map[string]any)
	keys, _ := dict["NS.keys"].([]any)
	vals, _ := dict["NS.objects"].([]any)
	if len(keys) != len(vals) {
		return nil
	}
	fields := map[string]any{}
	for i, k := range keys {
		if name, ok := a.get(k).(string); ok {
			fields[name] = a.get(vals[i])
		}
	}
	return fields
}

func noticeRead(root *os.Root, path string) (noticeArchive, any, error) {
	// Skip pipes and links before opening an archive.
	fi, err := root.Lstat(path)
	if err != nil || !fi.Mode().IsRegular() {
		return nil, nil, errors.New("missing notification archive")
	}
	f, err := root.Open(path)
	if err != nil {
		return nil, nil, err
	}
	defer f.Close()
	info, err := f.Stat()
	const limit = 2 << 20
	if err != nil || !info.Mode().IsRegular() || info.Size() > limit {
		return nil, nil, errors.New("invalid notification archive")
	}
	raw, err := io.ReadAll(io.LimitReader(f, limit+1))
	if err != nil || len(raw) > limit {
		return nil, nil, errors.New("notification read failed")
	}
	var doc map[string]any
	if _, err := plist.Unmarshal(raw, &doc); err != nil {
		return nil, nil, errors.New("invalid notification data")
	}
	top, _ := doc["$top"].(map[string]any)
	objects, _ := doc["$objects"].([]any)
	a := noticeArchive(objects)
	if doc["$archiver"] != "NSKeyedArchiver" || len(a) == 0 {
		return nil, nil, errors.New("unknown notification format")
	}
	return a, a.get(top["root"]), nil
}

var noticeBundle = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9_.-]{1,190}$`)
var noticeFolder = regexp.MustCompile(`^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$`)

// Only the app ID and an opaque deduplication key cross into Android.
func noticeKey(bundle string, fields map[string]any) string {
	if !noticeBundle.MatchString(bundle) || fields["ShouldPresentAlert"] != true ||
		fields["ScreenCaptureProhibited"] == true || fields["ContainsOneTimePasscode"] == true {
		return ""
	}
	if behavior, ok := fields["EventBehavior"].(map[string]any); ok {
		if v := behavior["interruptionSuppression"]; v != nil && v != int64(0) && v != uint64(0) {
			return ""
		}
	}
	id, ok := fields["AppNotificationIdentifier"].(string)
	if !ok || id == "" {
		return ""
	}
	sum := sha256.Sum256([]byte(bundle + "\x00" + id))
	return fmt.Sprintf("%x", sum[:16])
}

func noticesCmd(args []string) error {
	if len(args) != 1 {
		return errors.New("notices needs the guest UserNotifications directory")
	}
	root, err := os.OpenRoot(args[0])
	if err != nil {
		return err
	}
	defer root.Close()
	lib, top, err := noticeRead(root, "Library.plist")
	if err != nil {
		return err
	}
	return writeNotices(root, lib.fields(top), os.Stdout)
}

func writeNotices(root *os.Root, folders map[string]any, out io.Writer) error {
	for bundle, v := range folders {
		folder, ok := v.(string)
		if !ok || !noticeFolder.MatchString(folder) || !noticeBundle.MatchString(bundle) {
			continue
		}
		if info, err := root.Lstat(folder); err != nil || !info.IsDir() {
			continue
		}
		a, list, err := noticeRead(root, folder+"/DeliveredNotifications.plist")
		if err != nil || list == nil {
			continue
		}
		array, _ := list.(map[string]any)
		refs, _ := array["NS.objects"].([]any)
		for _, ref := range refs {
			if hash := noticeKey(bundle, a.fields(a.get(ref))); hash != "" {
				if _, err := fmt.Fprintf(out, "%s %s\n", bundle, hash); err != nil {
					return err
				}
			}
		}
	}
	return nil
}
