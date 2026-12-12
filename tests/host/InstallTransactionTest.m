// SPDX-License-Identifier: GPL-3.0-or-later
// xcrun --sdk macosx clang -fobjc-arc -framework Foundation tests/host/InstallTransactionTest.m -o /tmp/txn && /tmp/txn
#import "../../guest/installer/install_transaction.h"
#import "../../guest/installer/install_registration.h"
#include <assert.h>

static void makeDir(NSString *s) {
  assert([NSFileManager.defaultManager createDirectoryAtPath:s withIntermediateDirectories:YES attributes:nil error:nil]);
}
static NSString *at(NSString *path, NSString *leaf) { return [path stringByAppendingPathComponent:leaf]; }
static void exercise(int mode, BOOL renamed) {
  NSString *root = at(NSTemporaryDirectory(),NSUUID.UUID.UUIDString);
  NSString *entry = at(root,@"inbox/job"), *dir = at(root,@"application/UUID");
  NSString *old = at(dir,@"Original.app"), *data = at(root,@"Documents/data");
  NSString *next = renamed ? @"New.app" : @"Original.app";
  NSString *src = at(at(entry,@"input/Payload"),next), *dest = at(dir,next), *backup = at(entry,@".previous");
  makeDir(at(src,@"v2")); makeDir(data); makeDir(dir);
  if (mode != 5) makeDir(at(old,@"v1"));
  __block NSString *stage;
  __block BOOL rollback = NO;
  NSString *why = nil;
  @try {
    why = replaceInstall(entry,dir,@"local.example",next,mode != 5 && mode != 9,
                         ^BOOL(NSString *ident, NSString *path, BOOL required){
      if ([stage isEqual:@"registering"]) {
        assert(required && [path isEqual:dest] && realDirectory(at(dest,@"v2")));
        if (mode == 4) @throw @"stop";
        if (mode == 8) return matchesInstallRecord(dest, @"2", old, renamed ? @"2" : @"1");
        return mode == 0 && matchesInstallRecord(dest, @"2", dest, @"2");
      }
      assert(required == (mode != 5 && mode != 9));
      assert(mode == 5 ? path == nil : [path isEqual:old]);
      rollback = YES;
      return mode != 6;
    },^(NSString *state, NSString *error){
      stage = state;
      if ([state isEqual:@"moving"]) {
        if (mode == 1) assert(moveAside(src,at(entry,@"lost")));
        if (mode == 2) @throw @"stop";
        if (mode == 3) { assert(moveAside(old,backup)); @throw @"stop"; }
      }
    });
  } @catch (NSString *interruption) {
    assert(mode >= 2 && mode <= 4);
  }
  NSDictionary *j = [NSDictionary dictionaryWithContentsOfFile:at(entry,@".install.plist")];
  assert(j && realDirectory(data));
  if (mode == 0) {
    assert(!why && regularMarker(at(entry,@".committed")) && realDirectory(at(dest,@"v2")));
    assert(realDirectory(at(backup,@"v1")) && !rollback);
    assert(!restoreInstall(entry,j,dir,^BOOL(NSString *ident, NSString *path, BOOL required){
        assert(required == (mode != 5 && mode != 9));
        return YES;
      }));
    assert(realDirectory(at(dest,@"v2")));
  } else {
    assert(!regularMarker(at(entry,@".committed")));
    if (mode == 1 || mode >= 5) {
      assert(why && rollback);
      assert(regularMarker(at(entry,@".rolled-back")) == (mode != 6));
      assert([stage isEqual:(mode == 5 ? @"failed" : mode == 6 ? @"recovery" : @"restored")]);
    }
    for (int i=0; i<2; i++) {
      assert(restoreInstall(entry,j,dir,^BOOL(NSString *ident, NSString *path, BOOL required){
        assert(required == (mode != 5 && mode != 9));
        return YES;
      }));
      if (mode == 5) assert(absent(dest));
      else assert(realDirectory(at(old,@"v1")));
      assert(absent(backup) && realDirectory(data));
    }
  }
  assert([NSFileManager.defaultManager removeItemAtPath:root error:nil]);
}

int main(void) {
  @autoreleasepool {
    NSString *root = at(NSTemporaryDirectory(),NSUUID.UUID.UUIDString);
    NSString *drop = at(root,@"drop"), *claim = at(root,@"claim");
    makeDir(at(drop,@"Payload"));
    assert(markInstall(drop,@".install.plist") && markInstall(drop,@".committed"));
    assert(claimInstall(drop,claim) && absent(drop) && realDirectory(at(claim,@"input/Payload")));
    assert(absent(at(claim,@".install.plist")) && absent(at(claim,@".committed")));
    makeDir(drop);
    assert(!claimInstall(drop,claim) && realDirectory(drop));
    assert([NSFileManager.defaultManager removeItemAtPath:root error:nil]);
    for (int i=0;i<=9;i++) { exercise(i,NO); exercise(i,YES); }
    assert(!appName(@"../escape.app") && !appName(@"/foo.app") && !appName(@".app"));
    puts("20 install cases plus isolated inbox state passed");
  }
  return 0;
}
