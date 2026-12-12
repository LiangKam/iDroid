// SPDX-License-Identifier: GPL-3.0-or-later

// The app installer: puts the apps the Android side unpacked from IPA files into iOS.
//
// The app (app/src/.../Installer.java) unpacks an IPA's Payload/ into the inbox,
// /private/var/mobile/Media/iDroidInbox/NAME (as NAME.part, renamed when whole), then writes
// a byte to the FIFO .wake there. This daemon waits on that FIFO and installs every whole
// entry of the inbox, oldest first; also when it starts, for what came while iOS was not
// running. The Android history reads per-job results. Legacy senders get an iOS alert.
//
// How an app is installed: iOS 27's LaunchServices registers apps only for installd, and
// installd checks the signature an app came with (an IPA's own, or none, does not pass).
// What does: the bundle goes into a bundle container of containermanagerd's, the app gets
// its data container, and a rebuild of LaunchServices' database asks installd what is
// installed: it reports the bundles of its containers, ours too, and they are registered
// as user apps. Apps encrypted by the App Store (FairPlay) are refused: nothing here can
// decrypt them.
//
// It also tells the app when the Home Screen is up (SpringBoard has finished starting, its
// Apple logo boot screen gone): it writes kHomeReady, which the app watches (HomeReady.java)
// to end its boot animation. The app removes the file before it boots iOS.
#import <CoreFoundation/CoreFoundation.h>
#import <Foundation/Foundation.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <mach-o/fat.h>
#include <mach-o/loader.h>
#include <notify.h>
#include <sys/stat.h>
#include <unistd.h>
#include "install_transaction.h"

@interface LSApplicationWorkspace : NSObject
+ (instancetype)defaultWorkspace;
- (BOOL)_LSPrivateRebuildApplicationDatabasesForSystemApps:(BOOL)system internal:(BOOL)internal user:(BOOL)user;
- (BOOL)openSensitiveURL:(NSURL*)url withOptions:(NSDictionary*)options;
- (BOOL)applicationIsInstalled:(NSString*)bundleID;
- (BOOL)openApplicationWithBundleID:(NSString*)bundleID;
@end

@interface MCMContainer : NSObject
+ (instancetype)containerWithIdentifier:(NSString*)ident createIfNecessary:(BOOL)create existed:(BOOL*)existed error:(NSError**)error;
@property(readonly) NSURL* url;
@end

// CFUserNotification is marked unavailable on iOS in the SDK's headers; iOS's CoreFoundation
// has it (SpringBoard shows the alerts): the same symbol under a name of our own.
extern SInt32 displayNotice(CFTimeInterval timeout, CFOptionFlags flags, CFURLRef iconURL,
                                                  CFURLRef soundURL, CFURLRef localizationURL, CFStringRef alertHeader,
                                                  CFStringRef alertMessage, CFStringRef defaultButtonTitle)
    __asm__("_CFUserNotificationDisplayNotice");

static NSString* const kInbox = @"/private/var/mobile/Media/iDroidInbox";
// (Not in /var/run, which the boot makes anew: the app watches the directory.)
static const char kHomeReady[] = "/private/var/idroid/home-ready";

// kHomeReady once SpringBoard says it has finished starting (written whole: the app sees it
// appear by its name).
static void watchHome(void) {
  static int token;
  notify_register_dispatch("com.apple.springboard.finishedstartup", &token,
                           dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^(int t) {
    (void)t;
    mkdir("/private/var/idroid", 0755);
    char part[sizeof kHomeReady + 5];
    snprintf(part, sizeof part, "%s.part", kHomeReady);
    int fd = open(part, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    bool written = fd >= 0 && write(fd, "1\n", 2) == 2;
    if (fd >= 0 && close(fd) != 0) written = false;
    if (!written || rename(part, kHomeReady) != 0)
      NSLog(@"%s: %s", kHomeReady, strerror(errno));
    else
      NSLog(@"the Home Screen is up");
  });
}

// An alert on the iOS screen (it does not wait for the OK).
static void alert(NSString* title, NSString* message) {
  NSLog(@"%@: %@", title, message);
  displayNotice(0, 0 /* plain alert */, NULL, NULL, NULL, (__bridge CFStringRef)title,
                                  (__bridge CFStringRef)message, CFSTR("OK"));
}

// What is wrong with the app's executable, or nil: no 64-bit ARM code, or code the App
// Store encrypted (LC_ENCRYPTION_INFO_64 with a cryptid).
static NSString* executableProblem(NSString* path) {
  NSData* d = [NSData dataWithContentsOfFile:path options:NSDataReadingMappedIfSafe error:nil];
  if (d.length < sizeof(struct mach_header_64)) return @"Its executable is missing.";
  const uint8_t* base = (const uint8_t*)d.bytes;
  NSMutableArray<NSNumber*>* slices = [NSMutableArray array];  // offsets of arm64 Mach-Os
  uint32_t magic = *(const uint32_t*)base;
  if (magic == FAT_CIGAM) {
    uint32_t n = OSSwapBigToHostInt32(((const struct fat_header*)base)->nfat_arch);
    const struct fat_arch* a = (const struct fat_arch*)(base + sizeof(struct fat_header));
    for (uint32_t i = 0; i < n && (const uint8_t*)(a + i + 1) <= base + d.length; ++i)
      if ((cpu_type_t)OSSwapBigToHostInt32(a[i].cputype) == CPU_TYPE_ARM64) [slices addObject:@(OSSwapBigToHostInt32(a[i].offset))];
  } else if (magic == MH_MAGIC_64 && ((const struct mach_header_64*)base)->cputype == CPU_TYPE_ARM64) {
    [slices addObject:@0];
  }
  if (!slices.count) return @"It has no 64-bit ARM code.";
  for (NSNumber* o in slices) {
    uint64_t at = o.unsignedLongLongValue;
    if (at + sizeof(struct mach_header_64) > d.length) return @"Its executable is cut short.";
    const struct mach_header_64* mh = (const struct mach_header_64*)(base + at);
    uint64_t end = at + sizeof *mh + mh->sizeofcmds;
    if (end > d.length) return @"Its executable is cut short.";
    at += sizeof *mh;
    for (uint32_t i = 0; i < mh->ncmds && at + sizeof(struct encryption_info_command_64) <= end; ++i) {
      const struct load_command* lc = (const struct load_command*)(base + at);
      if (lc->cmdsize < sizeof *lc) break;
      if (lc->cmd == LC_ENCRYPTION_INFO_64 && ((const struct encryption_info_command_64*)lc)->cryptid)
        return @"It is encrypted by the App Store. Only decrypted IPA files can be installed.";
      at += lc->cmdsize;
    }
  }
  return nil;
}

static NSURL* container(NSString* cls, NSString* bundleID, NSError** err) {
  BOOL existed = NO;
  return [[NSClassFromString(cls) containerWithIdentifier:bundleID createIfNecessary:YES existed:&existed error:err] url];
}

static BOOL rebuildApps(NSString *ident, BOOL expected) {
  LSApplicationWorkspace *ws = [NSClassFromString(@"LSApplicationWorkspace") defaultWorkspace];
  BOOL rebuilt = [ws _LSPrivateRebuildApplicationDatabasesForSystemApps:YES internal:NO user:NO];
  BOOL present = [ws applicationIsInstalled:ident];
  NSLog(@"%@ registration: rebuild=%d present=%d expected=%d", ident, rebuilt, present, expected);
  return rebuilt && present == expected;
}

// Every job has its own small, atomic receipt. The Android picker never consumes
// a different job's completion, even after a restart or a multi-file share.
static BOOL receipt(NSString *entry, NSString *stage, NSString *detail) {
  NSString *dir = [kInbox stringByAppendingPathComponent:@".results"];
  if (mkdir(dir.fileSystemRepresentation, 0700) && errno != EEXIST) return NO;
  if (!realDirectory(dir)) return NO;
  NSString *file = [dir stringByAppendingPathComponent:entry.lastPathComponent];
  NSString *s = [NSString stringWithFormat:@"%@\n%@", stage, detail ?: @""];
  return [s writeToFile:file atomically:YES encoding:NSUTF8StringEncoding error:nil];
}

// Installs the entry (a directory with Payload/X.app). Returns why not, or nil when it did.
static NSString* installEntry(NSString* entry, NSString** name, ReportInstall report) {
  NSFileManager* fm = NSFileManager.defaultManager;
  NSString* payload = [entry stringByAppendingPathComponent:@"Payload"];
  NSArray* apps = [[fm contentsOfDirectoryAtPath:payload error:nil]
      filteredArrayUsingPredicate:[NSPredicate predicateWithFormat:@"pathExtension == 'app'"]];
  if (apps.count != 1 || !realDirectory(payload) || !appName(apps[0])) return @"The IPA file does not have one app in it.";
  NSString* app = [payload stringByAppendingPathComponent:apps[0]];
  if (!realDirectory(app)) return @"Invalid application directory.";
  *name = [apps[0] stringByDeletingPathExtension];
  // Info.plist in either format, binary or XML (what some tools that decrypt an IPA write): the
  // file's bytes through the parser that takes both, and its own words where it takes neither.
  NSError* why = nil;
  NSData* plist = [NSData dataWithContentsOfFile:[app stringByAppendingPathComponent:@"Info.plist"] options:0 error:&why];
  NSDictionary* info = plist ? [NSPropertyListSerialization propertyListWithData:plist options:NSPropertyListImmutable
                                                                         format:NULL error:&why] : nil;
  if (![info isKindOfClass:NSDictionary.class])
    return [NSString stringWithFormat:@"Its Info.plist cannot be read (%@).",
                                      why.localizedDescription ?: @"it is not a dictionary"];
  NSString* bundleID = info[@"CFBundleIdentifier"], *exe = info[@"CFBundleExecutable"];
  if (![bundleID isKindOfClass:NSString.class] || !bundleID.length || ![exe isKindOfClass:NSString.class] ||
      !exe.length || ![exe isEqualToString:exe.lastPathComponent])
    return @"Its Info.plist has no bundle identifier or executable.";
  id shown = info[@"CFBundleDisplayName"] ?: info[@"CFBundleName"];
  if ([shown isKindOfClass:NSString.class]) *name = shown;
  NSString* problem = executableProblem([app stringByAppendingPathComponent:exe]);
  if (problem) return problem;
  // What the Android side wrote is rw for its owner only: as an install leaves it.
  chmod(app.fileSystemRepresentation, 0755);
  for (NSString* rel in [fm enumeratorAtPath:app]) chmod([app stringByAppendingPathComponent:rel].fileSystemRepresentation, 0755);

  NSError* err = nil;
  NSURL* bundle = container(@"MCMAppContainer", bundleID, &err);
  if (!bundle || !container(@"MCMAppDataContainer", bundleID, &err))
    return [NSString stringWithFormat:@"No container for it: %@", err.localizedDescription];
  return replaceInstall(entry, bundle.path, bundleID, apps[0], ^BOOL(NSString *ident) {
    return rebuildApps(ident, YES);
  }, ^BOOL(NSString *ident) {
    return rebuildApps(ident, [[NSFileManager.defaultManager contentsOfDirectoryAtPath:bundle.path error:nil]
        filteredArrayUsingPredicate:[NSPredicate predicateWithFormat:@"pathExtension == 'app'"]].count > 0);
  }, report);
}

// Process old journals first. Never clear the inbox entry while its backup is needed.
static BOOL processEntry(NSString *entry) {
  NSString *name = entry.lastPathComponent;
  NSString *journal = [entry stringByAppendingPathComponent:@".install.plist"];
  NSString *done = [entry stringByAppendingPathComponent:@".committed"];
  __block NSString *stage = @"checking";
  ReportInstall report = ^(NSString *state, NSString *msg) {
    stage = state;
    receipt(entry, state, msg);
  };
  NSString *why = nil;
  if (regularMarker(done)) {
    stage = @"installed";
  } else if (!absent(journal)) {
    NSDictionary *j = regularMarker(journal) ? [NSDictionary dictionaryWithContentsOfFile:journal] : nil;
    NSString *ident = j[@"id"];
    if (![ident isKindOfClass:NSString.class] || !ident.length) {
      report(@"recovery", @"Cannot read the installation journal.");
      return NO;
    }
    name = ident;
    report(@"restoring", nil);
    NSURL *dir = [[NSClassFromString(@"MCMAppContainer") containerWithIdentifier:ident
                        createIfNecessary:NO existed:NULL error:nil] url];
    BOOL previous = [j[@"old"] isKindOfClass:NSString.class] && [j[@"old"] length] > 0;
    if (!dir || !restoreInstall(entry, j, dir.path, ^BOOL(NSString *bid) {
          return rebuildApps(bid, previous);
        })) {
      report(@"recovery", @"Interrupted install. Keep the inbox for recovery.");
      return NO;
    }
    stage = previous ? @"restored" : @"failed";
    why = @"Installation was interrupted.";
  } else if (!absent([entry stringByAppendingPathComponent:@".previous"])) {
    report(@"recovery", @"The previous app needs recovery.");
    return NO;
  } else {
    report(@"checking", nil);
    why = installEntry(entry, &name, report);
    if ([stage isEqual:@"recovery"]) return NO;
    if (!why) stage = @"installed";
    else if (![stage isEqual:@"restored"] && ![stage isEqual:@"failed"])
      stage = @"invalid";
  }
  if (!receipt(entry, stage, why)) {
    NSLog(@"Cannot save install receipt for %@", entry.lastPathComponent);
    return NO;
  }
  // Retire in one rename. A crash during recursive cleanup cannot replay the job.
  NSString *trash = [kInbox stringByAppendingPathComponent:
                      [@".retired-" stringByAppendingString:NSUUID.UUID.UUIDString]];
  if (!moveAside(entry, trash)) return NO;
  [NSFileManager.defaultManager removeItemAtPath:trash error:nil];
  // Android already displays the result for tracked jobs. Keep the alert for legacy senders.
  NSString *record = [@"/private/var/idroid/install-jobs" stringByAppendingPathComponent:entry.lastPathComponent];
  if (why && !regularMarker(record))
    alert([NSString stringWithFormat:@"Cannot install “%@”", name], why);
  return YES;
}

static void scan(void) {
  NSFileManager *fm = NSFileManager.defaultManager;
  NSArray *names = [[fm contentsOfDirectoryAtPath:kInbox error:nil] sortedArrayUsingSelector:@selector(compare:)];
  NSMutableArray *pending = [NSMutableArray array], *rest = [NSMutableArray array];
  for (NSString *n in names) {
    NSString *entry = [kInbox stringByAppendingPathComponent:n];
    if (!realDirectory(entry)) continue;
    if ([n hasPrefix:@".retired-"] && [[NSUUID alloc] initWithUUIDString:[n substringFromIndex:9]]) {
      [fm removeItemAtPath:entry error:nil];
      continue;
    }
    if ([n hasPrefix:@"."] || [n hasSuffix:@".part"]) continue;
    if (!absent([entry stringByAppendingPathComponent:@".install.plist"])) [pending addObject:entry];
    else [rest addObject:entry];
  }
  for (NSString *entry in [pending arrayByAddingObjectsFromArray:rest]) @autoreleasepool {
    if (!processEntry(entry)) break;
  }
}

// Only user-installed apps are eligible for shortcuts.
static NSArray* shortcutApps(void) {
  NSString* root = @"/private/var/containers/Bundle/Application";
  NSFileManager* fm = NSFileManager.defaultManager;
  NSMutableArray* apps = [NSMutableArray array];
  for (NSString* folder in [fm contentsOfDirectoryAtPath:root error:nil]) {
    if (![[NSUUID alloc] initWithUUIDString:folder]) continue;
    NSString* dir = [root stringByAppendingPathComponent:folder];
    for (NSString* name in [fm contentsOfDirectoryAtPath:dir error:nil]) {
      if (![name.pathExtension isEqualToString:@"app"]) continue;
      NSString* bundle = [dir stringByAppendingPathComponent:name];
      NSDictionary* info = [NSDictionary dictionaryWithContentsOfFile:
          [bundle stringByAppendingPathComponent:@"Info.plist"]];
      NSString* ident = info[@"CFBundleIdentifier"];
      if (![ident isKindOfClass:NSString.class] || !ident.length || ident.length > 255) continue;
      NSString* title = info[@"CFBundleDisplayName"] ?: info[@"CFBundleName"];
      if (![title isKindOfClass:NSString.class] || !title.length) title = name.stringByDeletingPathExtension;
      NSString* icon = @"";
      for (NSString* file in [fm contentsOfDirectoryAtPath:bundle error:nil]) {
        if ([file hasPrefix:@"AppIcon"] && [file hasSuffix:@".png"]) {
          icon = [@[folder, name, file] componentsJoinedByString:@"/"];
          if ([file containsString:@"60x60"]) break;
        }
      }
      [apps addObject:@{@"bundle":ident, @"title":title, @"icon":icon}];
    }
  }
  return apps;
}

static void publishShortcuts(NSArray* apps) {
  mkdir("/private/var/idroid", 0755);
  NSData* data = [NSJSONSerialization dataWithJSONObject:apps options:0 error:nil];
  [data writeToFile:@"/private/var/idroid/shortcut-apps.json" atomically:YES];
}

// The wake byte carries no authority. Only Android can write the private launch pipe.
// Each message fits in one atomic pipe write and names a single installed bundle.
static void launchShortcut(int fd) {
  char bytes[4096];
  ssize_t n = read(fd, bytes, sizeof bytes);
  if (n <= 0) return;
  NSString* input = [[NSString alloc] initWithBytes:bytes length:n encoding:NSUTF8StringEncoding];
  NSArray* lines = [input componentsSeparatedByString:@"\n"];
  if (lines.count < 2) return;
  NSArray* request = [lines[lines.count - 2] componentsSeparatedByString:@" "];
  if (request.count != 3 || ![[NSUUID alloc] initWithUUIDString:request[0]]) return;
  double age = NSDate.date.timeIntervalSince1970 - [request[1] doubleValue];
  if (age < -2 || age > 10) return;
  NSString* ident = request[2];
  NSArray* apps = shortcutApps();
  publishShortcuts(apps);
  NSString* status = @"missing";
  for (NSDictionary* app in apps) {
    if (![app[@"bundle"] isEqualToString:ident]) continue;
    LSApplicationWorkspace* ws = [NSClassFromString(@"LSApplicationWorkspace") defaultWorkspace];
    if (![ws applicationIsInstalled:ident]) break;
    BOOL opened = [ws respondsToSelector:@selector(openApplicationWithBundleID:)] &&
                  [ws openApplicationWithBundleID:ident];
    if (!opened) {
      void* framework = dlopen("/System/Library/PrivateFrameworks/SpringBoardServices.framework/SpringBoardServices", RTLD_LAZY);
      int (*launch)(CFStringRef, Boolean) = framework ? dlsym(framework, "SBSLaunchApplicationWithIdentifier") : NULL;
      if (launch) opened = launch((__bridge CFStringRef)ident, false) == 0;
    }
    status = opened ? @"opened" : @"failed";
    break;
  }
  [[NSString stringWithFormat:@"%@ %@", request[0], status]
      writeToFile:@"/private/var/idroid/shortcut-result" atomically:YES encoding:NSUTF8StringEncoding error:nil];
}

// Only fixed guest Settings pages may be requested; never accept arbitrary URLs or commands.
static void navResult(NSString *result) {
  [result writeToFile:@"/private/var/idroid/nav-result" atomically:YES encoding:NSUTF8StringEncoding error:nil];
}
static void showSettings(char command) {
  if (command=='E') {
    void *ax=dlopen("/usr/lib/libAccessibility.dylib",RTLD_LAZY);
    Boolean (*isEnabled)(void)=ax?dlsym(ax,"_AXSAssistiveTouchEnabled"):NULL;
    void (*enable)(Boolean)=ax?dlsym(ax,"_AXSAssistiveTouchSetEnabled"):NULL;
    if(enable && isEnabled) {
      // The bridge runs as root. Apply the preference to the mobile session as well.
      CFStringRef domain=CFSTR("com.apple.Accessibility"), user=CFSTR("mobile");
      for (NSString *key in @[@"AssistiveTouchEnabled", @"AssistiveTouchUIEnabled"])
        CFPreferencesSetValue((__bridge CFStringRef)key,kCFBooleanTrue,domain,user,kCFPreferencesAnyHost);
      CFPreferencesSynchronize(domain,user,kCFPreferencesAnyHost);
      enable(true);
      void (*enableUI)(Boolean)=dlsym(ax,"_AXSAssistiveTouchSetUIEnabled");
      if(enableUI) enableUI(true);
      CFStringRef *changed=(CFStringRef*)dlsym(ax,"kAXSAssistiveTouchEnabledNotification");
      if(changed && *changed) CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(),*changed,NULL,NULL,true);
      navResult(isEnabled()?@"AssistiveTouch enabled":@"AssistiveTouch enable requested");
      return;
    }
    command='A'; // An older firmware may expose only the Settings pane.
  }
  NSString *page = command=='W' ? @"WIFI" : command=='L' ? @"Privacy&path=LOCATION" : command=='A' ? @"ACCESSIBILITY&path=TOUCH_REACHABILITY_TITLE/AIR_TOUCH_TITLE" : nil;
  if (!page) return;
  NSURL *url = [NSURL URLWithString:[@"prefs:root=" stringByAppendingString:page]];
  navResult([@"opening " stringByAppendingString:page]);
  dlopen("/System/Library/Frameworks/CoreServices.framework/CoreServices",RTLD_LAZY);
  LSApplicationWorkspace *ws=[NSClassFromString(@"LSApplicationWorkspace") defaultWorkspace];
  BOOL ok=[ws respondsToSelector:@selector(openSensitiveURL:withOptions:)] && [ws openSensitiveURL:url withOptions:@{}];
  navResult([NSString stringWithFormat:@"%@ LS %@ (%@)",page,ok?@"opened":@"unavailable",NSStringFromClass(ws.class)]);
  if(!ok) {
    void *framework=dlopen("/System/Library/PrivateFrameworks/SpringBoardServices.framework/SpringBoardServices",RTLD_LAZY);
    Boolean (*openSettingsURL)(CFURLRef,Boolean)=framework?dlsym(framework,"SBSOpenSensitiveURLAndUnlock"):NULL;
    if(openSettingsURL) {
      Boolean opened=openSettingsURL((__bridge CFURLRef)url,false);
      navResult([NSString stringWithFormat:@"%@ SBS %@",page,opened?@"opened":@"unavailable"]);
    }
  }
}

int main(void) {
  @autoreleasepool {
    watchHome();  // first: SpringBoard may finish while the inbox is scanned
    dlopen("/System/Library/PrivateFrameworks/MobileContainerManager.framework/MobileContainerManager", RTLD_NOW);
    [NSFileManager.defaultManager createDirectoryAtPath:kInbox withIntermediateDirectories:YES attributes:nil error:nil];
    NSString* wake = [kInbox stringByAppendingPathComponent:@".wake"];
    struct stat st;
    if (lstat(wake.fileSystemRepresentation, &st) != 0 || !S_ISFIFO(st.st_mode)) {
      unlink(wake.fileSystemRepresentation);
      mkfifo(wake.fileSystemRepresentation, 0666);
    }
    // Read and write: there is always a writer (this), so a read waits instead of ending.
    int fd = open(wake.fileSystemRepresentation, O_RDWR | O_CLOEXEC);
    if (fd < 0) NSLog(@"%@: %s; looking every 10 s", wake, strerror(errno));
    int shortcuts = open("/dev/idroid-app-launch", O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (shortcuts < 0) NSLog(@"shortcut pipe unavailable: %s", strerror(errno));
    BOOL refresh = YES;
    while (true) {
      scan();
      if (refresh) @autoreleasepool { publishShortcuts(shortcutApps()); }
      refresh = NO;
      char buf[64];
      if (fd < 0) sleep(10);
      else {
        ssize_t count=read(fd,buf,sizeof buf);
        if(count<0 && errno!=EINTR) return 1;
        for (ssize_t i = 0; i < count; ++i) @autoreleasepool {
          if (buf[i] == 'P' && shortcuts >= 0) launchShortcut(shortcuts);
          else if (buf[i] == 'R' || buf[i] == '\n') refresh = YES;
          else showSettings(buf[i]);
        }
      }  // launchd starts it again
    }
  }
}
