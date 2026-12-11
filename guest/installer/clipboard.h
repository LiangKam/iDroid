// SPDX-License-Identifier: GPL-3.0-or-later
// Two unidirectional pipes. Each request and response fits in one atomic PIPE_BUF
// write on Android. No pasteboard data is persisted or logged.
@interface UIPasteboard : NSObject
+ (instancetype)generalPasteboard;
@property(nonatomic, copy) NSString *string;
@end

static void startClipboard(void) {
  dispatch_async(dispatch_get_global_queue(QOS_CLASS_UTILITY, 0), ^{
    const char *in = "/private/var/idroid/clip-in", *out = "/private/var/idroid/clip-out";
    mkdir("/private/var/idroid", 0755);
    for (int i = 0; i < 2; i++) {
      const char *path = i ? out : in;
      struct stat st;
      if ((mkfifo(path, 0600) && errno != EEXIST) || lstat(path, &st) ||
          !S_ISFIFO(st.st_mode) || (st.st_mode & 0077) || st.st_uid != geteuid()) return;
    }
    int fd = open(in, O_RDWR | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return;
    uint8_t buf[4096];
    for (;;) @autoreleasepool {
      ssize_t n = read(fd, buf, sizeof buf);
      if (n < 0 && errno == EINTR) continue;
      if (n <= 0) break;
      if (n < 9 || (buf[0] != 'R' && buf[0] != 'W')) continue;
      int reply = open(out, O_WRONLY | O_NONBLOCK | O_CLOEXEC | O_NOFOLLOW);
      if (reply < 0) continue;
      uint8_t status = 0;
      size_t size = 9;
      @try {
        static void *ui;
        if (!ui) ui = dlopen("/System/Library/Frameworks/UIKit.framework/UIKit", RTLD_LAZY);
        UIPasteboard *board = [NSClassFromString(@"UIPasteboard") generalPasteboard];
        if (board && buf[0] == 'W' && n > 9) {
          NSString *text = [[NSString alloc] initWithBytes:buf+9 length:n-9 encoding:NSUTF8StringEncoding];
          if (text) {
            board.string = text;
            if ([text isEqualToString:board.string]) status = 1;
          }
        } else if (board && buf[0] == 'R' && n == 9) {
          NSData *data = [board.string dataUsingEncoding:NSUTF8StringEncoding];
          if (data.length > sizeof(buf)-9) status = 2;
          else if (data.length) {
            memcpy(buf+9, data.bytes, data.length);
            size += data.length;
            status = 1;
          }
        }
      } @catch (NSException *exception) {
        NSLog(@"Clipboard request failed: %@", exception.name);
      }
      buf[0] = status;
      write(reply, buf, size);
      close(reply);
    }
    close(fd);
  });
}
