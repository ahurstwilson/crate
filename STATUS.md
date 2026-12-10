# Status

Update this at the end of every session.

## Where we are
Session 1 (Setup) is done. Release v0.1.4 installed on the Pixel on 10 Dec 2026, and v0.1.6 installed over it as an update (same key works).

### Done in Session 1
- Android project: Kotlin app, C++ audio engine on Oboe 1.11 (Prefab). Android Gradle Plugin 9.5, Gradle 9.9, target/compile SDK 37 (Android 17), min SDK 34. 64-bit ARM only (the Pixel 10).
- Modules: `app` (shell + first screen), `core:audio` (engine, gear status, 30 s audio memory), `core:storage` (folder, project files, safe saving), `core:bugreport` (button, shake, crash capture), and empty `feature:records`, `recorder`, `sampler`, `editor`, `studio`, `live`.
- First screen: name, version, gear panel (USB devices, audio devices, sample rate, buffer size, estimated output delay; refreshes when USB devices change), folder picker, "Create test project", list of the six tools.
- Bug report: red Bug button on every screen (base class `CrateActivity`) and three firm shakes. Zip has note, info + gear, log, screenshot, last 30 s of audio (silence for now: C++ ring buffer exists, nothing writes to it yet), and crash details. Shared through the share sheet. Kotlin crashes, native crashes and freezes are offered as a report on the next launch.
- Saving: folder picked with Android's folder picker on first run. Projects in `Projects/<name>/` with `project.json` (format version 1, migration hook with a backup first), `audio/`, `versions/` (last 20), `backups/`. Saves go temp file, check, rename; a cut-short save is recovered on open.
- Cloud build: `.github/workflows/build.yml`. Every push builds; pushes to `main` make a signed APK and a Release `v0.1.<build>`. Other branches build a check only (signed if the secrets exist).
- Signing key made in the cloud session, given to the user to add as 4 repository secrets (KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD) and to keep a backup. SHA-256 fingerprint: 77:0B:76:6B:AB:3E:D1:C8:CD:85:FA:48:C3:CD:1E:1E:34:AD:36:BB:70:EF:39:92:F7:AD:52:11:3B:2E:67:56. The build log prints the fingerprint so a key change is easy to spot.
- Google developer verification: not enforced in the UK yet (only Brazil, Indonesia, Singapore, Thailand from 30 Sep 2026, and only for apps from certain stores). Global in 2027. Before then, decide: free "limited distribution" developer account (no ID, up to 50 devices) or the phone's one-time "advanced flow" (24 h wait).

### Install route that worked
Brave or Chrome on the Pixel → github.com/ahurstwilson/crate/releases/latest → Assets → crate-0.1.x.apk → open from the download notification or the Files app → Update. Build numbers count every cloud build, so versions skip numbers; that's fine.

### Seen on the phone (first look, Bluetooth headphones, no hub)
- Gear panel works: 48000 Hz, buffer 192 frames (burst 96), AAudio low latency exclusive.
- Output delay estimate said 5.8 ms through Bluetooth LinkBuds: Android doesn't report Bluetooth delay, so this number is wrong for Bluetooth. Real measured delay comes later.
- Gear list is cluttered (phone-internal "type 25/28/24" entries, repeats). Tidy it after real use with the gear.
- User first picked "Music" itself as the folder; suggested switching to Music/Crate.

### First test round results (10 Dec 2026)
- Bug reports work by button: two zips saved to the user's Drive folder "Crate bug reports", each complete (note, info, log, screenshot, 30 s WAV at 48 kHz stereo). No errors in the logs. Shake not confirmed separately.
- Folder switched to Music/Crate. User tapped Create test project (result not reported; check the folder or ask).
- How the user sends reports: Drive folder "Crate bug reports", then downloads the zip on the laptop and attaches it to the session.
- Not yet tested: hub + 2i2 (available this evening), Push 2 (not in the studio today; available on a later day).

## Next: Session 2, Test app (the user has said go)
From plan.html: the gear checks: 2i2, Push 2, pad timing, screen capture, FX loop delay. Ends with a results note: what works, what needs changing in the plan.
- Start with what works without the Push 2 (it isn't available yet): the 2i2 in and out, measured delay (round trip, to replace the output estimate), screen capture, FX loop delay.
- Real input should start filling the 30 s audio memory used by bug reports.
- Tidy the gear list (hide phone-internal entries and repeats).

## Decisions still open, needed for Session 3 (Records)
1. Records as a web tool first, or straight into the app?
2. Discogs folders and notes: does the user use them?
3. How much key help: just "works / clashes", or suggestions too?

## Checks the user is doing
- Spotify screen-recording test
- WARM2 manual, page 14 (is the FX loop parallel or an insert?) and channel switching
- Trying Crate Chopper
- Discogs personal access token: done (the user keeps it; it goes into the app's settings, never the repo)
- Signed in to GitHub in Chrome on the Pixel: done
- Repository is public (noticed in Session 1). Fine for installs; make it private if the plan and code shouldn't be visible.

## Note for Session 1
The work laptop has no git or GitHub CLI. Preferred route: run the build sessions in Claude Code on the web, working on a private GitHub repo, so nothing is installed on the laptop.
