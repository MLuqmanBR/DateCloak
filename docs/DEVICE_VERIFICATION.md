# Device verification

DateCloak was verified on an Android 14 device with Shizuku's shell UserService
(UID 2000). No UI automation was used on the phone: file operations were driven
through the debug broadcast harness in debug builds and checked independently.
The release APK does not contain that harness.

## 45-fixture corpus

A fresh copy of the 45-file corpus was pushed to a temporary work folder on the
device and applied by the real Shizuku UserService.

- **45/45 files:** filesystem atime and mtime both equal to the target instant.
- No `.datecloak-*` leftovers after the job.
- Pulled results compared with the clean reference output:
  - `exiftool -G1 -time:all -a -s` (System lines excluded): **0 differing files**
    across all 45.
  - Old-date residual scan: **0 hits** for all 36 non-archive metadata files;
    archives intentionally retain inner dates inside their entries.
  - Functional decoders: all OK — Pillow/ffmpeg for images, ffmpeg for audio and
    video, document libraries, zip/XML checks, pikepdf, and archive integrity
    checks.
  - Archive and plain-text file bytes: identical to source fixtures.
  - Decoded-pixel MD5 for JPEG, PNG, GIF, WebP, TIFF, HEIC and AVIF: identical to
    source fixtures (7/7 formats; RAW validated separately).

## Real-world files

- The engine was tested with a real screenshot JPEG carrying partial EXIF and a
  metadata-less chat JPEG. Both reported success with verification `ok` and
  `remainingOldValues=0`.
- The metadata-less file had no embedded dates to change; only its filesystem
  and MediaStore dates changed.

## Sparse-metadata sweep (v0.2.4)

15 metadata-sparse files across image, audio, video and document families
(PNG, WebP, GIF, MP3, FLAC, OGG, FLV, MKV, AVI, ODT, EPUB, RTF, TXT, PDF, ZIP)
were applied through the debug harness. All 15 reported success, with
verification `ok=true` and `remainingOldValues=0`.

## Crash recovery

- Terminating the exact UserService PID during a 300 MB camera RAW copy left a
  staged `.tmp` and `.journal`; the original file stayed intact with its old
  timestamp and MD5.
- Reconnecting a fresh UserService and listing the directory triggered recovery:
  journal and temporary file were removed and the original was untouched.
- The `.bak` restore path was verified separately: a journal referencing a
  missing original restored the backup and removed the journal and temp file.
- Unit tests cover crash before swap, after backup rename, after temp rename,
  and tampered-path rejection.

## Host checks

- `./scripts/check.sh`: 167 engine tests, 5 app tests, 0 failures; debug build
  and Android lint pass.

## Still not covered

- No screenshot automation or visual UI test suite is included.
- Real user media files were never used as test input; only copies in a
  temporary work folder were processed.
- Platform limits remain as documented in the README: `ctime`/`btime` and
  MediaStore `date_added` cannot be changed; ZIP DOS timestamps resolve to 2 s;
  archive internals are never edited; C2PA-signed SVGs are blocked by default.
