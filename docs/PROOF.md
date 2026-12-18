# Format proof

DateCloak's rewrite engines were validated against a 45-file fixture corpus.
Each fixture started with sentinel dates; the reference pass rewrote every
settable date to one target instant and then checked the result. The same
corpus was later rewritten through the app's Shizuku UserService on an Android 14
device.

## Corpus

45 valid files, covering:

- **Images (7):** JPEG, PNG, WebP, TIFF, GIF, HEIC, AVIF
- **Camera RAW (3):** DNG, CR2, NEF
- **Video (8):** MP4, MOV, 3GP, MKV, WebM, AVI, WMV, FLV
- **Audio (7):** MP3, FLAC, OGG/Opus, WAV, AIFF, M4A, WMA
- **Documents (11):** PDF, DOCX, XLSX, PPTX, ODT, ODS, ODP, EPUB, SVG, RTF,
  TXT (negative control)
- **Archives (9):** ZIP, 7z, RAR, TAR, TAR.GZ, GZ, BZ2, XZ, ZSTD

## Results

- **45 files verified, 0 failures.**
- 36 non-archive files (35 with embedded dates plus a plain-text negative
  control): every embedded date field rewritten to the target; old-date
  residual scan found **0 hits** in raw bytes, decompressed ZIP entries and PDF
  streams; ExifTool readback found **0 old dates** and the target present in all
  35 metadata-bearing files.
- Functional checks all passed: image and media decoding, document libraries,
  zip/XML checks, PDF parsing, SVG XML parsing, RAW validation and archive
  integrity checks.
- Archived entries were not modified by rule: the 9 archive files are
  byte-identical inside; only the archive file's own timestamps changed.
- Decoded-pixel MD5 for JPEG, PNG, GIF, WebP, TIFF, HEIC and AVIF was identical
  to the source fixtures (7/7).
- On device, all 45 files received the target filesystem atime/mtime; pulled
  phone bytes matched the clean reference (0 mismatches) for the 36
  non-archive files; MediaStore `date_modified` and `datetaken` were updated
  for the test video while `date_added` remained the indexing time by design.

## Fields covered

- **Images:** EXIF DateTimeOriginal/CreateDate/ModifyDate, OffsetTime*,
  SubSecTime*, GPSDateStamp/GPSTimeStamp; XMP CreateDate/ModifyDate/MetadataDate
  and DateCreated; IPTC DateCreated/TimeCreated/DigitalCreationDate/Time;
  PNG `tIME`; GIF/WebP metadata chunks.
- **Camera RAW:** IFD0 ModifyDate; ExifIFD DateTimeOriginal/CreateDate,
  OffsetTime*, SubSecTime*; XMP creates/modifies/DateCreated; MakerNote and
  image data preserved.
- **Video:** ISO `mvhd`/`tkhd`/`mdhd` creation and modification; QuickTime
  `©day` / ContentCreateDate strings; 3GP `yrrc`; Matroska `DateUTC` and Tags
  DATE; AVI ICRD; ASF CreationDate; FLV AMF0 MetadataDate.
- **Audio:** ID3v2.2/2.3/2.4 date frames and ID3v1 year; Vorbis
  DATE/YEAR/ORIGINALDATE/RELEASEDATE/ENCODINGDATE; WAV `bext` and `INFO` ICRD;
  ASF CreationDate.
- **Documents:** PDF Info `/CreationDate` and `/ModDate` plus XMP; OOXML core
  properties and ZIP entry times; ODF meta dates and ZIP entry times; EPUB OPF
  dates; RTF date groups; SVG XMP dates and `dc:date`.
- **Archives:** filesystem timestamps only; inner entries untouched.

## Limits confirmed by the proof

- `ctime` and birth time cannot be set on Android/Linux.
- ZIP DOS timestamps have 2-second resolution; the extended Unix timestamp is
  written as well.
- MediaStore `date_added` cannot be set through the shell content provider;
  `date_modified` and `datetaken` can.
- C2PA-signed SVG manifests cannot be edited without invalidating the
  signature; such SVGs are blocked by default.
- Camera RAW support follows the TIFF structure; unsupported variants are
  reported instead of guessed at.
