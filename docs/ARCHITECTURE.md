# DateCloak Architecture

DateCloak is a local-only Android app (Kotlin + Jetpack Compose) that replaces filesystem and embedded timestamps using Shizuku's shell identity (UID 2000).

- App process: UI, Room/DataStore, foreground ApplyService, Shizuku bridge.
- UserService process: file browser, `:engine` format parsers/writers, staged write + verification.
- Every file: staged copy → rewrite → verify → atomic replace → optional backup rollback.

See [`README.md`](../README.md) for capabilities, formats and known limits, and
[`DEVICE_VERIFICATION.md`](DEVICE_VERIFICATION.md) / [`PROOF.md`](PROOF.md) for
the verification record.
