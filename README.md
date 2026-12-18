<div align="center">

<img src=".github/banner.png" alt="DateCloak — precise, local-first timestamp rewriting for Android" width="100%">

<br>
<br>

**Precise, local-first timestamp rewriting for Android.** Pick files, choose a date,
and every settable timestamp changes — filesystem times, embedded metadata dates
and MediaStore fields — with a preview before writing and verification after.
Everything runs on your phone through Shizuku.

<br>

[![Version](https://img.shields.io/badge/version-0.2.5-6D5DF6?style=flat-square)](https://github.com/MLuqmanBR/DateCloak/releases/tag/v0.2.5)
[![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-16245C?style=flat-square)](#requirements)
[![Shizuku](https://img.shields.io/badge/access-Shizuku%20shell-16245C?style=flat-square)](#requirements)
[![Offline](https://img.shields.io/badge/network-none%20at%20runtime-16245C?style=flat-square)](#privacy)
[![Licence](https://img.shields.io/badge/licence-MIT-16245C?style=flat-square)](LICENSE)
[![Signed](https://img.shields.io/badge/APK-signed-2FB56B?style=flat-square)](#verify-the-download)

<br>

**[Install](#install)** ·
**[Use](#use)** ·
**[Formats](#formats)** ·
**[Privacy](#privacy)** ·
**[Build from source](#build-from-source)** ·
**[Verify the download](#verify-the-download)**

</div>

---

## Install

Download `DateCloak-0.2.5.apk` from the
[Releases](https://github.com/MLuqmanBR/DateCloak/releases) page and install it
on your phone.

DateCloak needs **Shizuku** to do its work. Install Shizuku from its own project,
start it over wireless debugging or ADB, then open DateCloak and grant Shizuku
access when the Shizuku prompt appears. DateCloak does not ask for storage
permission itself; its file engine runs as the shell user (UID 2000) through
Shizuku. There is no root requirement.

The release APK is signed with the DateCloak release key. A debug build signed
with the Android debug key cannot update over it, and vice versa; uninstall one
before installing the other. Uninstalling removes the app's Activity history and
settings, not your files.

---

## Requirements

| | |
|---|---|
| System | Android 8.0 (API 26) or newer. Developed and tested on Android 14 |
| Access | Shizuku installed, running, and permitted for DateCloak; file work runs as the shell identity (UID 2000) |
| Storage | Shared storage as exposed to Shizuku; DateCloak itself requests no storage permission |
| Network | None at runtime. The app declares no `INTERNET` permission |
| Optional | A gallery/media database for thumbnails and album browsing; manual folder browsing works without it |

Shizuku has to be started again after a reboot, as with any Shizuku-based app.
Without Shizuku running, DateCloak cannot modify files.

---

## Verify the download

Every release APK is signed with the DateCloak release key, so you can confirm
the copy you downloaded is the one that was built.

**Certificate fingerprint**

```
ab810ade5d84335f2914f108c41ee4615f6d63ec7f171c9458ab4a91f7a6f789
```

Verify the APK with Android's `apksigner`:

```bash
apksigner verify --print-certs DateCloak-0.2.5.apk
```

You should see `Signer #1 certificate DN: CN=DateCloak, OU=Releases, O=DateCloak, C=IN`
and the certificate SHA-256 digest above. The release APK uses APK Signature
Scheme v2.

`SHA256SUMS` is attached to the release. To check both the APK and its checksum:

```bash
sha256sum -c SHA256SUMS
```

**If the fingerprint or checksum does not match, do not install the APK.** A
mismatch means the file changed after it was built.

---

## Use

| Where | What you can do |
|---|---|
| **Home** | **Choose photos & files** opens the gallery: photos, videos and audio as tiles with thumbnails, duration badges, sort by newest/oldest/name/largest, and filters by media type or folder. **Browse folders** (advanced) opens the full filesystem browser. |
| **Set dates** | Every selected file has its own date by default, starting at the device's current time. Tap any file to change its date and time in the calendar/time sheet, including time zone and **Now** / **Yesterday** shortcuts. **Same for all** is an optional shared date. |
| **Review** | Files are grouped into **Ready**, **Needs attention** and **Can't change**. Blocking warnings must be excluded first. Expand any file to see before → after values and a thumbnail. Archive inner entries staying untouched is the default and is not shown as a warning. |
| **Apply** | Runs as a foreground service with progress and per-file verification. Results show verified status, updated counts, issues and per-file dates. A crash-recovery journal restores interrupted backups on the next run. |
| **Activity** | Past jobs with filters **All**, **Completed** and **Issues**. Tap an entry for its files and details. Tap **Select**, choose any entries, tap the trash icon and confirm to remove those records. Deleting Activity entries never changes your files. |
| **Settings** | Theme mode (System / Light / Dark), Material You wallpaper colours or accent presets/custom colour, update Gallery after changes, keep a backup copy, change files in place (advanced), and allow signed SVG edits. |

Only metadata fields that actually exist in a file are changed and verified.
DateCloak does not invent EXIF, XMP, ID3 or other metadata in a file that never
had it; for such a file, only the settable filesystem and MediaStore dates
change.

Activity history is stored locally on the device and is kept to the most recent
200 jobs. Clearing an entry from Activity removes it from that local record; it
is not an undo.

---

## Formats

| Family | Formats | What is rewritten |
|---|---|---|
| Images | JPEG, PNG, GIF, WebP, TIFF, HEIC, AVIF, SVG | EXIF capture/digitized/modify dates and GPS timestamps, XMP creates/modifies/metadata dates, IPTC dates, PNG `tIME`/`eXIf`, and the format's own metadata chunks |
| Camera RAW | DNG, CR2, NEF | EXIF dates in the TIFF structure; MakerNote and image strips are preserved byte-for-byte |
| Video | MP4, MOV, 3GP, MKV, WebM, AVI, WMV, FLV | ISO container creation/modification (`mvhd`/`tkhd`), Matroska `DateUTC`, AVI `INFO` dates, ASF properties, FLV metadata dates plus ISO date strings |
| Audio | M4A, MP3, AIFF, FLAC, OGG, WAV, WMA | ID3v2.2/2.3/2.4 frames (including date frames of different lengths), Vorbis comments, RIFF `bext`/`INFO` dates, ASF properties, QuickTime dates |
| Documents | PDF, DOCX, XLSX, PPTX, ODT, ODS, ODP, EPUB, RTF, TXT | PDF Info and XMP dates, OOXML core properties, ODF meta dates, EPUB OPF dates, RTF date groups, ZIP entry timestamps; TXT is filesystem-only |
| Archives | ZIP, 7z, RAR, TAR, tar.gz, GZ, BZ2, XZ, ZST | The archive file's filesystem timestamps only — inner entries are never modified |
| Everything else | Unknown extensions | Filesystem access and modification times only |

Every supported file also gets filesystem access/modification times
(`atime`/`mtime`). Formats are detected from file contents, not just the
filename extension.

---

## How it works

```
Gallery / folder picker
        │
        ▼
 Shizuku UserService (shell identity, UID 2000)
 ├── detect format → read existing dates
 ├── stage a copy → rewrite → verify the changed file
 ├── atomic replace (optional backup copy; optional in-place mode)
 └── crash-recovery journal restores interrupted writes
        │
        ▼
 Room Activity + shareable report (app process)
```

- **Preview first.** Every file is planned before anything is written, showing
  the fields that will change and blocking warnings.
- **Verified after writing.** Each changed file is checked against the target
  date and scanned for leftover old values; unverified replacements are reported
  as issues, not successes.
- **Staged replacement.** Files are rewritten as a staged copy and replaced
  atomically. Interrupted jobs leave a journal and are recovered on the next run.
- **No hidden cloud path.** Parsers and writers are in this repository under
  `engine/`; the Android UI, service and Shizuku bridge are under `app/`.

---

## Privacy

- No network request is made at runtime. The app has no `INTERNET` permission.
- No accounts, uploads, analytics, telemetry or crash reporting.
- File rewriting happens locally through the Shizuku UserService on the device.
- A report is shared only when you tap **Share report**; it goes through
  Android's share sheet to the app you choose.
- Activity history and settings are stored locally. Android cloud backup is
  disabled for the app.
- Clearing Activity entries removes only those local records; your files and
  their dates are not touched.

---

## Build from source

Requirements: JDK 17 and the Android SDK with platform 35 (compileSdk 35); the
project uses the Android Gradle Plugin 8.7.3.

```bash
git clone https://github.com/MLuqmanBR/DateCloak.git
cd DateCloak
./scripts/check.sh              # engine tests, app tests, debug build, lint
./gradlew :app:assembleDebug    # app/build/outputs/apk/debug/app-debug.apk
```

A release build signed with your own keystore reads an untracked
`keystore.properties` in the repository root (`storeFile`, `storePassword`,
`keyAlias`, `keyPassword`) and is built with `./gradlew :app:assembleRelease`.
The release signing key used for the published APK is not in this repository.

### Tests

`./scripts/check.sh` runs the engine and app unit tests, assembles the debug APK
and runs Android lint.

Current results: **167 engine tests, 5 app tests, 0 failures**, debug build and
lint pass. On-device verification through the debug harness covered the 45-file
format corpus, real-world screenshot and metadata-less chat JPEGs, and
metadata-sparse files across image, video, audio and document families. See
[`docs/PROOF.md`](docs/PROOF.md), [`docs/DEVICE_VERIFICATION.md`](docs/DEVICE_VERIFICATION.md)
and [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

---

## Known limitations

- **Shizuku is required.** DateCloak does not use root and does not request
  broad storage permissions directly; if Shizuku is not running, file writes
  cannot happen.
- **`ctime` and `btime` cannot be set** on Android/Linux; the system updates
  inode change time whenever metadata changes. MediaStore's **Date added** is
  intentionally left unchanged; other gallery dates update when **Refresh
  Gallery after changes** is on.
- **Archive inner entries are never modified.** Only the archive file's own
  timestamps change.
- **ZIP DOS timestamps have 2-second resolution.** The extended Unix (UT)
  timestamp is written as well.
- **Encrypted/password-protected PDFs are rejected** rather than modified.
- **C2PA-signed SVGs are blocked by default** because editing removes their
  signature; **Allow signed SVG edits** enables it explicitly.
- **Camera RAW support follows the TIFF structure.** Unsupported RAW variants
  are reported as unsupported instead of being guessed at.
- **A few unusual structures fail explicitly:** compressed PNG XMP `iTXt`,
  Ogg comment headers spanning multiple pages, compressed ID3v2.2 tags, and
  malformed/truncated files.
- **Automated screenshot/UI tests are not included.** The app is covered by
  unit tests, the debug shell harness and on-device use.

---

## Licence

DateCloak is MIT licensed. See [LICENSE](LICENSE). Third-party components used by
the app — including AndroidX, Kotlin, kotlinx.serialization, Room, Shizuku and
PDFBox-Android — remain under their own licences. The launcher icon sources are
in [`tools/icon`](tools/icon) and the brand notes in [`docs/BRAND.md`](docs/BRAND.md).
