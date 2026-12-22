# Status

Update this at the end of every session.

## Where we are
**22 Dec: NEXT BUILD (the user said yes, 22 Dec; start it when the user says go, testing carries on first): decks on the tracklist.** Each record line gets Deck 1 or Deck 2 (alternating by itself, changeable by tapping the line); a new "Mixed out here" line (pick the deck that went out, the other deck's record carries on); no mixed-out line = works as now (a new record takes over). Set review checks the whole overlap (e.g. B laid over A); Save as tracks keeps A as one file and B as its own; Even out levels, stems, the radio show and the Mixcloud tracklist follow the same cuts; old recordings open as alternating decks. Same build: tapping a Marker line offers "Change to a record…" (a one-tap Marker during the set, named and given a deck afterwards). Why: the user can't tap Now playing… mid-mix, and their 22 Dec set had B played over A then mixed out with A carrying on. Comes with tests and a test round. Push 2 editing step 1 moves after this.
**16 Dec: release v0.1.70 has Session 11 (effects pedals on Studio tracks) and the 16 Dec fixes (Lead's Character, the Swing hint, Studio losing changes when the phone turns). Test rounds: A13 (pedals) and A12 (fixes). Release v0.1.75 (16 Dec) adds Session 12 (keys, chords and a piano view); its test round is A14. Still waiting for test rounds: A11 steps 16–20, A1 (pad patterns), A2 (layering). Release v0.1.85 (16 Dec) adds Session 13 (the new look, then the radio show builder); its test rounds are A15 and A16. Release v0.1.92 (16 Dec) adds Session 14 (publishing a show to Mixcloud); its test round is A17. Release v0.1.98 (17 Dec) adds Session 15 (your records as tracks: Save as tracks… on a recording); its test round is A18.**
**17 Dec: Session 16 (stems: research and a first trial; sliding between pads in Notes mode) is released as v0.1.107 (17 Dec, the user said go). Test rounds A19 (stems trial) and A20 (sliding between pads). The stems model file is on the GitHub release `stems-model-1` (a pre-release, not an app release).**
**19 Dec: D1 (Push 2 gear test) passes: pads light in quarters, soft/hard hits, buttons seen (timing number not reported yet). Found: pads stopped when the phone locked; in D2 the knobs didn't change pitch and no buttons lit (likely Gear tests still holding Push 2: Android lets one screen send to it). Release v0.1.109 (19 Dec, the user said go): screen stays on while Push 2 is connected (Gear tests and Sampler); Gear tests lets go of Push 2 when you leave it; the Sampler's Push 2 line says when another screen holds it; knob and button messages go in the log (tag CratePush). On v0.1.109 the kit's Push 2 line stuck on "Looking for Push 2…" (Push connected while the kit loaded, then the screen was built over it). Release v0.1.111 (19 Dec, the user said go): the line keeps Push's state, Push relights after the kit loads, dim buttons at white palette 16 (10 was nearly black), Push states logged. D2 passed on v0.1.111 (19 Dec). Release v0.1.113 (19 Dec, the user said go): Push knobs reordered to match the screen (pitch, volume, pan, filter, attack, release); closing Push (the phone locked by hand) now clears all pads and buttons and waits 80 ms before closing the port (some pads stayed lit). Locking the phone stopped Crate, so Push stopped. **The user asked for it to keep working locked (release v0.1.118, 19 Dec, the user said go): while a kit is open with Push 2 connected, `PushService` (foreground, mediaPlayback, notification "Crate: Push 2 is playing <kit>") keeps Crate awake; if the screen goes off (`isInteractive` false) the kit keeps its sound and Push 2 (`locked`); leaving the kit, another screen or unplugging Push 2 stops them. Test round D3.**
**19 Dec, C3 (set review) started: the graphs show, but they aren't clear to the user yet (explained in chat; test more). A two-record test, only the first tapped: the second record wasn't spotted. Why: each record played about 3.5 minutes, so the 7 minutes after the one tap were under the 8 minutes it needed (lowered to 3 minutes in v0.1.118). It also needs the tempo to move by 2.5% or more and stay moved, and can't see a record that was matched to the first one's tempo.**
**19 Dec, A19: a split worked and saved its 4 stems, then crashed (`FormatFlagsConversionMismatchException` in StemsActivity: the trials line ran `.format` on text holding "battery 80% (charging)"). It crashes after every split while charging, before the trials line is written, so the timing was lost. Fixed in v0.1.118. The user thinks the stems' sound can be better (later). Timing from the user: about 4 minutes for a 6:47 track (about 0.6× its length; cores not noted, default 4), phone a little warm, charging from the hub. Much better than the 3–8 minutes guessed for 5 minutes. Retried on v0.1.120: no crash; done in 2:47 for a 4:33 track (0.61×, 6 cores, charging), phone 31.6 °C before, 38.3 °C after. Same track at 4 cores: 2:57 (6 cores only about 6% quicker). So a 5-minute track takes about 3 minutes; 4 cores is enough. The user said always use 4: the 2 / 4 / 6 cores choice is taken off the screen (release v0.1.124).**
**19 Dec: the user asked for the screen to stay on while recording, and for the app to lock only with the side button. Release v0.1.120 (19 Dec, the user said go): `CrateActivity` sets `keepScreenOn` on every screen's top view, so no Crate screen times out; screens that clear the window flag after a job don't undo it.**
**21 Dec: on v0.1.120, Review again still didn't spot the second record. Release v0.1.124 (with always 4 cores for stems): the review now shows the tempo it heard every 30 s in each stretch it checked (or says none was long enough), also in the log, to see whether the tempo really changed. Adding a record by hand works today: the recording's bar, then "Add what's playing here…".**
**21 Dec: playback on a recording's screen glitches (electronic-sounding, not in the same places, phone speaker; clean while recording): the player's 200 ms buffer ran dry. Release v0.1.124 (21 Dec, the user said go): `WavPlayer` 1 s buffer filled before it starts, audio thread priority, logs when it runs dry; `StemsPlayer` 300 ms and audio priority.**
**21 Dec: the user asked for the screen upside down (easier with the hub's cable at the top). Release v0.1.126 (21 Dec, the user said go): every screen follows the phone's Auto-rotate all four ways, upside down included (`SCREEN_ORIENTATION_FULL_USER` in `CrateActivity`; the Kit's big-wave return accepts upside down).**
**Testing: every round, with what a pass looks like, is in `TESTING.md` (and the PDF `docs/Crate test checklist.pdf`, built by `docs/make_testing.py` from `docs/testing_data.py`). Update its statuses when results come in.**
**Fill-in page: "Crate test rounds", https://claude.ai/artifact/PHr6YRZqLbsBvvjpQyZ7qb (slug b4833500-fbb4-464c-928d-a1cb963c197a). The user ticks steps there and it saves itself. It has every round from `docs/testing_data.py` (step ids like "A11-6"), plus the first page's rounds from 15 Dec with their marks under "Earlier rounds". When rounds are added to the checklist, add them to this page too, keeping its saved marks (the JSON in `<script id="data">`). Read results from it with read_artifact.**
Session 6 (Sampler, part a) first version is in release v0.1.38 (11 Dec 2026); v0.1.40 (14 Dec) adds trimming (Trim silence, end tabs). Waiting for its first test round. Sampler part b (note mode, sample packs, drum kits) is in release v0.1.42 (14 Dec). Crate's own drums and Recorder part b's first half (levels) are in release v0.1.45 (14 Dec). **Session 5 (Recorder part b): both halves built; set review is in release v0.1.47 (14 Dec). Session 7 (Editor, part a) is built (14 Dec), on the branch, waiting for the user's go to release. Testing backlog: Editor round, Sampler rounds 1–2, Recorder round 1 (2i2 parts), Recorder round 2 (levels), set review (needs decks), Records deck tests.** The user will test the whole Sampler afterwards (rounds 1 and 2). The user said "Sampler now" after Recorder (a): Recorder part b (Session 5: levels, set review, drift) is skipped for now, not dropped.
Session 4 (Recorder, part a) first version is in release v0.1.29 (11 Dec 2026), waiting for its first test round. Session 2 (Test app) is still open for the gear tests. Session 3 (Records) first version done (v0.1.26); its deck tests wait until the turntables and mixer are back. Session 1 (Setup) is done. Release v0.1.4 installed on the Pixel on 10 Dec 2026, and v0.1.6 installed over it as an update (same key works).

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

## Session 2, Test app: in progress
Push 2 isn't available yet; the hub and 2i2 are available on the evening of 10 Dec 2026.

### Built (first gear-test build)
- Audio engine (`core/audio/src/main/cpp/engine.cpp`): full-duplex Oboe streams (output callback reads the input), 48 kHz, low latency, exclusive, Unprocessed input preset. Picks the USB interface automatically (`AudioDevices.pick`). Input fills the 30 s bug-report memory. Lock-free FIFO for recording. Glitch, input-gap and disconnect counters.
- Gear tests screen (`GearTestActivity`, button on the first screen):
  1. Listen: input meters for both 2i2 inputs, delay estimates, glitch counts.
  2. Round trip: 8 noise bursts out, found again in the input by correlation; median, spread, match strength, polarity. Shown in the gear panel and bug reports as "Round trip (measured)".
  3. Record 20 s to `Tests/recording-….wav` (24-bit).
  4. Pad timing: 4 built-in drum sounds on touch-down; touch→audio-buffer time plus output delay.
  5. Other apps: 10 s capture through screen-capture permission (foreground service) to `Tests/other-apps-….wav`; reports sound or silence.
  - Results list, saved as `Tests/results-….txt`, and logged (tag CrateTest) so they're in bug reports.
  6. Push 2 (`core/push/Push2.kt`, Android MIDI, no USB prompt): switches Push 2 to User mode (sysex F0 00 21 1D 01 01 0A 01 F7), pads in four coloured quarters play the four test sounds with velocity, flash white while held; MIDI-arrival-to-audio timing kept apart from screen pads; other buttons shown as hex. Not yet tried on a real Push 2.
- Round 1 (10 Dec, office, phone only): the user saw nothing happen on "Record 20 seconds". Likely cause: listening wasn't started and the message only went to the results list at the bottom. Now the record, delay and Push tests start listening by themselves, show progress, and fail with a reason if no audio arrives.
- Round 1, continued (0.1.11, office): recording test with the phone's mic works. The file saved to Music/Crate/Tests and played back fine on the phone with headphones. Drive backup isn't built yet; the user shares files to Drive by hand.
- Gear list tidied: phone-internal routes hidden, repeats merged.
- C++ syntax-checked against Oboe 1.11.2 headers; Kotlin only checked by the cloud build.

### Round 2 results (11 Dec, v0.1.17, no Push 2; turntables and mixer lent out)
- Other apps: YouTube in the Brave browser records with sound. Spotify gives silence (blocks capture, as expected). Plan stands: Spotify only by ear, never recorded.
- Pads on the phone speaker: sound, and they feel very quick.
- Hub: charges the phone with the 2i2 connected. The user thinks the app saw the 2i2 (not confirmed).
- Pads with headphones on the 2i2: no sound. Likely causes: listening was started before the 2i2 was plugged in, so the sound stayed on the phone or stopped when the route changed; or the 2i2's headphone knob was down. Fix in the next build: the test screen moves to the 2i2 by itself when it's plugged in or out (and after any route change), shows "Playing through" and "Listening to", and the pads start the sound themselves.
- 2i2 not used for sound (11 Dec): the phone saw "Focusrite Scarlett 2i2 4th Gen" on USB, through the hub and directly, but Android listed no USB audio device and even YouTube stayed on the speaker. Holding 48V while plugging the 2i2 in (Focusrite's way to switch off Easy Start) left it offering sound, but nothing changed until **the phone was restarted**. After the restart, sound plays through the 2i2's headphones. The gear panel now shows what each USB device offers, and warns "plugged in, but Android hasn't set it up for sound" with this fix.
- Results file 13:37 (0.1.19): Crate used the Scarlett 2i2 for input and output: 48 kHz, 192-frame buffer (burst 96), 2 input channels, exclusive. Pad timing wasn't in the file (now added to saved results), and tapping pads while starting started the streams twice (now guarded).
- Pads through the 2i2 (0.1.21): output part 3–6 ms; touch→buffer avg 19.4 ms, worst 2602.6 ms, "about" 23–25 ms. The 2.6 s worst was a hit that landed while the sound was starting or switching device, and it inflated the average. Such hits (waiting over 0.5 s) are no longer counted in the next build. Asked the user to Reset pad timing and re-measure over about 20 taps.
- Pads re-measured after a reset (0.1.21, 20 taps): touch→buffer avg 14.8 ms, worst 24.2 ms; plus output about 4–5 ms; so about 20 ms after the screen sees the finger, about 25–30 ms finger to ear. Audio path excellent; the touchscreen pipeline is the slow part. On-screen pads are fine for triggering, loose for finger drumming; Push 2 expected about 5–10 ms (to measure). Next build asks for unbuffered touch dispatch on the pads.
- Pads on 0.1.23 (unbuffered touch, after reset, 20 taps): avg 13.3 ms, worst 18.4 ms. Earlier runs: 12.4/19.0 and 14.8/24.2. No real change: about 12–15 ms is the Pixel's touchscreen floor. Conclusion: on-screen pads for triggering; Push 2 for playing (to measure).
- No mic to hand yet. Turntable, mixer, round-trip and FX loop tests wait until they're back.

### Cables (10 Dec)
The user's RCA ↔ 6.35 mm jack cables aren't to hand tonight, so the FX loop, round-trip and turntable-recording tests wait. Needed: 2 × "2× RCA to 2× 6.35 mm mono jack" (WARM2 FX send/record out → 2i2 inputs; 2i2 line outputs → WARM2 FX return/line in). 2i2 Direct Monitor must be off for the FX loop.

Tonight without cables: the hub charging the phone with the 2i2 connected; the 2i2 found and opened (Start listening says "Using: in/out Scarlett 2i2"); pads and other apps heard through headphones on the 2i2; a mic on input 1 if one with a cable is to hand.

### Full test round once cables are here (hub + 2i2)
1. Install the new version. First screen: gear panel should list the 2i2 once, without the "type 24/25/28" entries.
2. Gear tests → Start listening; allow the microphone. Play a record: both meters move, no CLIP.
3. Round trip through the mixer (2i2 out → WARM2 line in; record out → 2i2 in), then through the FX loop.
4. Record 20 seconds; check the WAV on the laptop.
5. Pads with a record playing: does it feel instant?
6. Other apps: Spotify and YouTube.
7. Save results, then send one bug report (it should now hold real audio).

### Still to do in Session 2
- Try the Push 2 test when the Push 2 is available.
- Results note and plan changes after the tests.

## Session 3, Records: first version built (10 Dec 2026)
Built in its own session, alongside the open Session 2 tests. The gear-test screen wasn't touched. Release v0.1.13 is the first with Records.

### Built
- `feature/records`: first screen has "Open Records".
- Discogs: "Discogs" button → paste the personal token → Import. The token is encrypted with a key in the phone's secure key store (`TokenVault`), never logged, never in the repo. Import reads the whole collection, then each record's tracklist at about one a second (Discogs' limit), so ~10 min per 500 records the first time. It runs while the app is open; Stop/close and Import again carries on where it left off. Re-import never overwrites BPMs; records gone from Discogs are kept and marked.
- Saved to `Records/records.json` in the user's folder (safe save, last 20 in `Records/versions/`).
- Record screen: details, speed (33/45/not sure), tracks by side. Track screen: tap pad (uses the touch's own time, straight-line fit, ± shown), type a BPM, halve/double, per-side speed, "Goes well next" (5 closest by tempo, allowing half/double time and 33/45), send to deck 1/2.
- Pitch guide: deck 1 (playing, with its current fader), deck 2 (cueing). Shows the % for deck 2, smallest range (±8/16/24), a fader picture and words ("about a third of the way from the middle towards +"), how far that moves the pitch, meet halfway, other ways (half/double time, 33↔45). Tap either deck there, and save the tap to the track. Swap decks.
- Records list: search, "Tracks by BPM" with a from/to filter for planning sets.
- Trainer (silent): picks two tracks with BPMs within ±8%, gives deck 1 a fader setting, hides the BPMs; you match deck 2 by ear, enter where its fader ended up, and get a score and "the beats slip by a beat every N seconds". Rounds are saved.
- Unit tests for the tempo maths and Discogs parsing (17), run in every cloud build.

### Fix after the first import (10 Dec, v0.1.15)
The import stopped with "No internet connection" when the phone locked (Android cuts background apps off the internet), and "tap Import again" pointed at a button hidden in the Discogs pop-up. Now: the import runs as a foreground service with a progress notification, so it stays online when locked; a dropped connection waits and retries for up to 10 minutes instead of stopping; the Records screen keeps the screen on while importing and shows Stop / Carry on next to the progress line. Android may ask once to allow notifications.

### Listen and online lookup (10 Dec, user said both; v0.1.17)
- Track screen → **Listen**: 30 s from the 2i2 (or the phone mic if no USB input), analysed on the phone: BPM to 0.01 (tempo by beat-strength search over the whole clip) and key (note-profile match). Nothing is saved but the result. Tested on made-up audio (within 0.05 BPM); real records still to test.
- Keys are never shown by name: "found", "works with ✓", "clashes ✗", "between keys". Key wheel rules: same, next door, or relative major/minor; pitch changes move the key (rounded to a step; more than ⅓ step off → "between keys"). Used in "Goes well next" (clashes drop down) and the pitch guide.
- Track screen → **Look up online**: Deezer (no key, BPM only) and GetSongBPM (free key, BPM and key; they ask for a credit link, shown as "BPM data from GetSongBPM.com"). Records → Discogs → More: GetSongBPM key, and "Look up BPMs online for tracks without one" (background, same notification as the import). Looked-up BPMs/keys are marked "looked up" and never overwrite tapped or listened ones. The GetSongBPM address (api.getsong.co) and fields couldn't be checked from the cloud session: check on the phone.
- Track fields added (bpmSource, key, keySure, keySource); format still 1, older files read fine.

### Review of the Records code (11 Dec, v0.1.25)
Fixed:
- Safety: if records.json existed but couldn't be read, Records started empty, and the next save would have overwritten the collection. Now it opens the newest good copy from versions/, or refuses with a message; it never starts empty over a real file.
- Listen through a phone mic (little bass) could give double the BPM (98.6 → 197.2 in tests): a fast result with a clear beat at half speed is now halved. Its "sure" measure called pure noise sure; now it measures how far the beat stands out (noise ≈ 0, music ≈ 1).
- Pitch guide: the pitch note and the key line could disagree (0.35–0.5 of a step); the 33/45 tricks now get their own key check (45 at 33 moves the key about 5 steps); looked-up BPMs are marked on the decks.
- Trainer only uses BPMs you tapped or Listened to, not looked-up ones.
- GetSongBPM: asks for the song itself when its search answer has no tempo or key; its key is kept out of the log (logs go into bug reports); a 404 counts as "not found".
- A refused Discogs token says so instead of offering "Carry on".
- Android 15+ stops long data-sync services after about 6 hours; the import now stops cleanly then instead of crashing.
Tests: 34 unit tests now, including Listen on made-up "phone across a room" audio, a record played fast, noise, the lookup matching, and opening a file saved by 0.1.13.
Known, left for now: a pitch-guide deck remembers its track by position in the tracklist, so a re-import that reorders tracks can point it at a different track; a collection item Discogs sends that can't be read is marked "no longer in your Discogs collection".

### First real Listen (11 Dec, v0.1.25)
- Electric Relaxation through the phone mic (from the laptop): Listen 196.50, tapping 98.2. Half of 196.50 is 98.25, so the beat was measured right but doubled; the 0.1.25 halving rule wasn't firm enough for swung hip-hop. A made-up boom-bap test reproduced it (88 → 176); the rule is now firmer (anything over 150 is halved unless there's almost nothing at half speed). 35 tests.

### Records test round 2 (no turntables or mixer needed; v0.1.25)
1. Import: start Carry on / Import, lock the phone, come back later. Notification with progress? Did it finish?
2. Listen with the phone mic: play a track from your collection on the laptop or iPad (YouTube is fine), Listen. Then tap along to the same track and compare. Listen twice: same answer?
3. Listen through the 2i2, if a cable from the iPad/laptop headphone socket to a 2i2 input is to hand.
4. Keys: Listen to two tracks you know mix well, then check "Goes well next" and the pitch guide say "works with".
5. Look up online: one track, then Discogs → More → look up all. With a GetSongBPM key if you've got one. Compare a looked-up BPM with Listen.
6. Pitch guide with those BPMs: do the numbers make sense? Does a 45 get a "play at 33" option, with a key check?
Waits for the decks: Trainer, Listen from a turntable, the pitch guide for real.

### Not in this version
- Tap BPM on a Push 2 pad (after the Push 2 test), cover pictures, writing BPMs back to Discogs notes, exact BPM and tempo maps (need recordings).

### Records test round 1 (office, no sound needed, 15–30 min)
1. Install the new version. First screen → Open Records.
2. Discogs → paste the token → Import. Watch the count; carry on with the steps below while it runs.
3. Open a record you know. Is the tracklist right, with sides? Is the speed right?
4. Tap along to a track you can hear in your head or on headphones (8+ taps), Save. Try Halve/Double.
5. Tap a few more tracks on different records, then open one and look at "Goes well next".
6. Pitch guide: one track on each deck. Does the % and the fader position make sense? Try deck 1's fader buttons and Swap.
7. Records list → Tracks by BPM, with a from/to range.
8. Trainer → New round (needs 2+ tapped tracks). Later, at the decks, try a round for real.
9. Tell me: anything confusing, wrong, or missing; send a bug report if something breaks.

### Records: parked until the decks are back (11 Dec)
The user wants to test the rest with the decks, and asked to move on to the next part. Waiting for the decks:
- Listen from a turntable through the 2i2 (and Electric Relaxation again: expect about 98.2 on 0.1.26).
- Trainer rounds; the pitch guide in real use; whether the fader positions read right on the AT-LP140XPs.
Not tried yet either: the import with the phone locked (Discogs → More → Re-read every tracklist, then lock), online lookup, keys "works with" on two tracks known to mix.
Later, if wanted: tap BPM on a Push 2 pad (after the Push 2 test), BPMs written back to Discogs notes, cover pictures. Exact BPM and tempo maps come with the Recorder.

## Session 4, Recorder (a): first version built (11 Dec 2026)
Built on branch `claude/jolly-hamilton-ezll2y`, merged into main: release v0.1.29. The gear-test screen and the audio engine weren't changed (the Recorder uses the engine's existing recording path).

### Built
- First screen: "Open Recorder" and "Open Crate (your recordings)".
- **Recorder** (`feature/recorder`): pick Mixer (2i2), Phone mic or Other apps; meters (L/R, −6 dB target line) and plain advice ("Good level", "Quiet: turn the gain up", "Too loud…"), clip count. Big red Record; Stop asks first.
- Records in a foreground service (notification with a running clock), so it carries on with the screen off or another app open.
- **Crash-safe:** the WAV (24-bit, 48 kHz) goes straight into `Projects/<name>/audio/recording.wav` in the user's folder as it records; every 2 s the header is updated and everything forced to storage. The tracklist is saved on every change, the length every 30 s. If Crate dies, the next time Recorder or Crate opens it repairs the file and says "Recording rescued". Limit: one file holds about 4 hours; it stops there and says so.
- **2i2 dropping out** (cable, hub): a red "Sound dropped out" line goes in the tracklist, and recording carries on in the same file once the 2i2 is back.
- **Now playing:** tap it as a record goes on (the time is taken at the tap), then pick the record (recently played first, search by artist/title/label/track) and the track, or "Just the record", or "Type it in". "Next: A2 …" adds the next track on the same side in one tap. "Marker" adds a numbered marker. Tap a line to move it 5 s, change the text or delete it.
- **Crate** (list of recordings, read straight from the project folders): each recording plays back (through the 2i2 if plugged in), shows its tracklist; tap a line to play from there or move it to where it's playing; add what's playing or a marker at the play position; rename (renames the folder too); share the tracklist as text for Mixcloud (music only, "0:00  Artist – Title"); share the WAV; export a zip to `Exports/<name>.zip` (WAV, full tracklist, Mixcloud tracklist, project.json) and share it (e.g. to Drive).
- Project file format 2: projects say which tool made them. Old test projects are upgraded on open, with a backup in `backups/` first.
- Tests: 15 new unit tests (WAV writing, clipping, repair after a cut-short write, the 4-hour limit, the format upgrade, tracklist text and times, "Next"), run in every cloud build with the Records tests.

### Not in this version (later, or part b)
- Level guide against each record and evening out levels afterwards, set review, drift, exact BPM and tempo maps (part b).
- Automatic Drive backup (later; share/export by hand for now, as decided). FLAC and MP3 export (with Publish).
- Push 2 marker/now-playing buttons (after the Push 2 test). Importing audio or video files. Splitting a side into tracks.
- A Room index for Crate: the list reads the folders directly, fine for now; add the index when it gets slow.

### Recorder test round 1 (hub + 2i2 + laptop, about 30 min)
Cable: laptop headphone out → 3.5 mm stereo to 2 × 6.35 mm jack → 2i2 inputs 1 and 2 (line, gain low).
1. Install the new version. First screen → Open Recorder. Allow the microphone and notifications.
2. Mixer (2i2) selected; play music on the laptop. Do both meters move? Turn the 2i2 gain until it says "Good level".
3. Record. Tap Now playing → pick any record and track (pretend it's playing). Try Next, and Marker. Search for a record by name.
4. Lock the phone for 2 minutes. Unlock: is the clock still going, and the notification there?
5. While recording, unplug the 2i2's USB from the hub for 5 seconds, plug it back. Red "Sound dropped out" line? Does the clock carry on and the meters come back?
6. Stop. Tap Open it: play it back, tap a tracklist line → Play from here, then "Move it to where it's playing now". Rename it.
7. Crash test: start a new recording, wait 30 s, then Settings → Apps → Crate → Force stop. Open Crate again → Open Recorder: "Recording rescued"? Does it play to the end?
8. Other apps: select Other apps, Record, allow the capture, play YouTube for 30 s, Stop.
9. Share the tracklist (to Keep or email yourself) and Export as zip → Drive. On the laptop, open the WAV: clean, no gaps?
10. Tell me what's confusing, wrong or missing; bug report if something breaks.
Phone-mic only (in the office): steps 3, 4, 6, 7 work with "Phone mic" too.

### Results of the no-cable round (11 Dec, v0.1.29)
- Phone mic recording, lock screen, playback, tracklist editing, rename: all good.
- 2i2 unplug: "Sound dropped out" line appeared and recording carried on. The advice said "Quiet (−40 dB): turn the gain up": the 2i2 with no cable in reads about −40 dB of hiss. Now anything under −36 dB over 30 s says "Hardly any sound coming in… is the music playing and the cable in?". Zip fix confirmed on 0.1.31: extracted on the laptop, WAV played in Media Player.
- Crash test (Force stop): rescued, plays to the end. Other apps (YouTube): good.
- Zip export to Drive downloaded as a file with a ".44" type: Drive named the upload after the share subject, the recording name "Recording 11 Dec 2026 21.44" without ".zip". Fixed in v0.1.31: shared files are named with their ending (.zip, .wav), and new recordings are named "Recording 11 Dec 2026, 21:44" (no dots). For the file already on Drive: rename it to end in .zip.

- 11 Dec: the user clarified the round was done with the phone mic only, the 2i2 not connected. So the 2i2 unplug test hasn't really been done yet.

### Recorder: still to test when the 2i2 is connected again
- 2i2 unplug test: 2i2 on the hub, Mixer (2i2), Record ~20 s, pull its USB out (red "waiting for the 2i2"), plug back after ~5 s: red "Sound dropped out" line, clock carries on, file plays start to end.
- With the laptop-to-2i2 cable (3.5 mm stereo to 2 × 6.35 mm jack): set the gain with real music until "Good level"; a long recording (30+ min) with the screen off; check the WAV on the laptop.
- Level advice (v0.1.35): Phone mic in a quiet room should say "Hardly any sound coming in", not mention the 2i2.
- With the decks back: record a real vinyl set with Now playing.

### Recorder test round 1, no cable version (11 Dec: no laptop-to-2i2 cable to hand)
1. Phone mic: play music on the laptop speakers near the phone. Record about 2 minutes with Now playing, Next and Marker; lock the phone for 1 of those minutes.
2. Stop → Open it: play back, Play from here, move a line, rename.
3. 2i2 unplug test (records silence, that's fine): 2i2 on the hub, Mixer (2i2), Record, unplug the 2i2's USB for 5 s, plug back. Red "Sound dropped out" line, clock carries on?
4. Crash test: record with Phone mic for 30 s, then Settings → Apps → Crate → Force stop. Reopen → Recorder: "Recording rescued"? Plays to the end?
5. Other apps: YouTube for 30 s.
6. Share the tracklist; Export as zip → Drive; open the WAV on the laptop.

## Session 6, Sampler (a): first version built (11 Dec 2026)
Chopping and pads. Part b (sample packs and drum kits, Push 2 note mode with scale lock and chords) comes later, as do note repeat, the 16-step sequencer and resampling.

### Built
- First screen: "Open Sampler". Sampler screen: "New kit from a recording", "New kit from a file (MP3, WAV, FLAC…)", and your kits.
- **Pick the part** (up to 2 minutes): an overview of the whole recording or file, tap to start there, lengths 2 s to 2 min, nudge buttons, Listen, and for recordings "Start at a track" from the tracklist. "Chop it" makes the kit. Files other than WAV are decoded first (Android's own decoders; first 20 minutes of very long files).
- **Kits** are projects (tool "kit") in `Projects/<name>/`: `project.json` (where the sound came from, down to the track playing then; the cuts; the 64 pads' settings) and `audio/sample.wav`, the kit's own copy (24-bit 48 kHz stereo; 44.1 kHz files are converted). The original is never touched. Saves itself 1.5 s after each change; last 20 versions kept.
- **Cutting:** Hits (with a fewer/more slider), Equal (2–64 parts), Beat (BPM found from the beat, or from the length for short loops; ±1/±0.1, Tap, Half, Double; a slice every ¼ beat to a bar; drag the first cut and the grid follows), By hand (long-press the wave to add, drag a cut's tab to move, "Remove this pad's cut"). Cuts snap to a zero crossing, a touch early, so slices don't click. Undo (one step). Pinch or buttons to zoom.
- **Pads:** banks A–D of 16 (blue, green, red, grey), pad 1 bottom left like Push 2. Several fingers at once; sound starts on touch-down. Tap the wave to play the slice there.
- **Per pad:** pitch ±24 (faster/slower, like a record), volume to 200%, pan, filter (darker ← off → thinner), attack and release fades, reverse, One-shot / Hold / Loop, cut-off groups 1–4. Each pad cuts itself off when hit again.
- **Push 2:** connects by itself on the kit screen. All 64 pads at once (A bottom left, B bottom right, C top left, D top right), velocity, lit in the bank colours, white while held. The first six knobs: pitch, volume, pan, filter, attack, release of the last pad played (the screen's order since 19 Dec). Tried on the real Push 2 on 19 Dec (D2): all work.
- **Export pads as WAVs:** `Exports/<kit name>/A01.wav…`, raw slices with a 2 ms fade at each end (pad settings not applied).
- **Engine** (`engine.cpp`): one stereo sample, 64 slices, 32 voices, 4-point interpolation for pitch, state-variable filter, equal-power pan, soft limiting above −1 dB. With no input running, what's played goes into the 30 s bug-report memory, so reports from the Sampler have sound. If the Recorder is recording, the Sampler stays silent (they share the sound engine) and says so.
- Tests: 15 unit tests (hits found within 5 ms before each hit, also with a chord behind them; sensitivity; equal parts; beat grid; BPM from a loop's length and from the beat; resampling 44.1→48 kHz; kit save/open; Push grid). The engine's sampler was also run on the build machine with stand-in streams: one-shot, loop and release, cut-off groups, pitch, reverse, pan, filter, many pads at once staying under full scale.

### First feedback (11 Dec, v0.1.38)
- "I need to be able to trim the sample": a sound recorded from YouTube has silence at the start and end. Added in v0.1.40: **Trim silence** (finds where the sound really starts and ends; new kits do it by themselves) and **Untrim**; cutting (Hits, Equal, Beat) works only inside the trimmed part, and the silence is grey on the wave. Fine-tune by dragging the first cut (the start) or the selected slice's **end tab** at the bottom of the wave. On the last slice that sets where the whole sound ends; on any other slice it trims just that slice, so it stops before the next cut. Undo covers trims too. Kit format: `trimStart`, `trimEnd`, `ends` (older kits read fine).

### Sampler test round 1 (phone only, headphones or the 2i2, about 30 min)
1. Install the new version. First screen → Open Sampler.
2. New kit from a recording: pick one with music in it. Tap the picture somewhere with drums, choose 10 s, Listen. Move it with the nudge buttons until it starts on a beat. Chop it.
3. Hits: tap the pads. Move the fewer/more slider: do the cuts land on the drums?
4. Equal → 8, then Beat: is the BPM right? Try Tap, Half/Double, and a slice every ½ beat.
5. By hand: long-press the wave to add a cut; drag a cut's tab; Undo.
6. One pad: pitch up and down, filter both ways, Reverse, Loop (hold the pad), Hold. Put two pads in cut-off group 1 and hit one then the other.
7. Two fingers at once on different pads. Does it feel quick enough to play?
8. Leave the kit and open it again from the Sampler screen: all as you left it?
9. New kit from a file (an MP3 from the phone, or a WAV).
10. Export pads as WAVs; check `Exports/<kit>/` on the laptop.
11. With the Push 2 when it's available: pads, how hard you hit, lights, the six knobs.
12. Tell me what's confusing, wrong or missing; bug report (it now holds the last 30 s of what the Sampler played) if something breaks.

## Sampler (b): built 14 Dec 2026 (the user said carry on building, test it all after)
In release v0.1.42.

### Built
- **Pads / Notes switch** on the kit screen, above the pads. In Notes, the 16 pads play the selected pad's slice up and down, low at the bottom left, every pad in key ("scale lock"), so they all work together. Blue pads are the home note. − / + Octave (two each way), and **Chords**: each pad plays three notes that work together.
- **In key with what?** By itself, the slice's own key, found by listening to the slice (or the whole sound if the slice is unclear; if neither is clear, it says the notes may clash). **Match a record…** picks a track from Records whose key is known (search by artist or title): the notes move to work with that record. Kept in the kit (`matchKey`, `matchName`). Keys are never shown by name.
- **Push 2 in Notes:** all 64 pads play notes, each row a few notes above the one below (like Push's own layout); home notes blue, others dark grey, green while held; velocity works. Buttons: **Note** switches pads/notes, **Session** goes back to pads, **Octave up/down**, **Scale** turns chords on and off. Button numbers taken from Ableton's Push 2 notes; not tried on a real Push yet.
- **Sounds screen** (Sampler → "Sample packs and sounds"): **Import a sample pack (zip)** copies its sounds into `Samples/<pack>/` in your folder as they are (the zip's folders kept, one outer folder left out), plus licence and read-me files. A `pack.json` lists each sound with its kind (kick, snare, closed hat, open hat, clap, rim, tom, cymbal, percussion, shaker, bass, vocal, keys and synths, fx, other: from the file and folder names), length, loop or single hit, and BPM if the name says. AIFF files are left out (Android can't play them) and it says how many. If `pack.json` is missing, it's made again from the files.
- Browse by pack and kind, search names, tap a sound to hear it. **Pick** up to 64, then **Make a kit from the picked sounds**: one sound per pad, silence trimmed off single hits (loops kept exactly as they are).
- **Make a drum kit from this pack:** bank A is laid out like a drum kit (row 1: kick, snare, closed hat, open hat; row 2: clap, rim, percussion, shaker; row 3: toms and percussion; row 4: cymbals, a second kick and snare); gaps filled with other hits; banks B–D get the rest. A kit holds 2 minutes in all; long sounds are shortened to fit, and it says so.
- **Licence and read-me files** button, with a reminder that most packs allow the sounds in your own music but not shared on their own.
- Engine: notes are separate from pad hits (up to 32 sounds at once in all); a note retriggered cuts itself off smoothly; a note's let-go uses the pad's release fade.
- Tests: 11 more (scale steps, layouts, chords, moving to a record's key, kinds from names, loops and BPM from names, drum kit layout, joining sounds, shortening, pack and kit files). Engine notes checked on the build machine (chords, note off, notes alongside pad hits).

### Not in this part
Velocity layers and round-robin (several takes of one hit), note repeat, the 16-step sequencer, resampling.

### Sampler test round 2 (phone, headphones; Push 2 if it's there; about 30 min)
1. Open a kit with a sung or played note on a pad (not a drum). Select that pad, tap **Notes**. Play the pads: does it sound in tune all over? Do the blue pads sound like "home"?
2. − / + Octave. Turn on Chords and play a few pads.
3. **Match a record…**: pick a track with a known key (one you've used Listen on). Play along with the record if you can: does it work with it?
4. Sampler → Sample packs and sounds → **Import a sample pack (zip)**: any free pack from the phone's Downloads. How long did it take? Are the kinds right (kicks as kick, and so on)?
5. Tap sounds to hear them; try a kind and a search.
6. Open one pack → **Make a drum kit from this pack**. Play bank A: kick, snare, hats where you'd expect?
7. Pick 6 sounds from different kinds → Make a kit. Do they all play on pads 1–6?
8. Licence and read-me files: does it open them?
9. With the Push 2: Note button, play notes, Octave, Scale (chords). Do the button lights make sense?
10. Bug report if anything goes wrong; tell me what's confusing or missing.

## Sampler extra: Crate's own drums (14 Dec)
The user asked for drums built in, so there's something to play without downloading a pack. Sounds screen → **Add Crate's own drums**: 20 sounds made by the app with maths (3 kicks, 2 snares, clap, 2 closed hats, open hat, rim, 3 toms, crash, ride, cowbell, clave, 2 congas, shaker), written to `Samples/Crate drums/` as WAVs, then offers to make a drum kit of them in one tap. No licence issues: the app made them. They sound like a plain drum machine.

## Session 5 (Recorder part b): started 14 Dec 2026
The user said go ("start recorder session 4b") after Sampler b. Split into two halves:
1. **Levels** (built 14 Dec, in v0.1.45): level guide while recording, Even out levels afterwards, Records remembers how loud each record ran.
2. **Set review** (built 14 Dec, in v0.1.47): the set as a row of records with the blends between, drift in each blend, the fader change that would have held it, exact BPMs from the recording, suggested records where none was tapped.
Not in part b: splitting a side into tracks, video, click and crackle reduction, importing audio and video files, automatic Drive backup.

### Built (first half: levels)
- **Loudness** is measured the way streaming sites do (the "LUFS" standard): weighted like the ear hears, and averaged, with gaps and quiet bits left out.
- **Level guide while recording**, under the meters, once a second:
  - Loudness now: quiet / good / loud.
  - Once a record has played 50 s (30 s for the blend, then 20 s to measure): "This record is 3 dB quieter than the last: bring its channel gain up a little" (or louder, or "about as loud as the last ✓").
  - For the first 50 s of a record that Records knows: "Last time this record ran 2 dB quieter than usual: start with its gain up a little."
- **Even out levels** (on a recording's screen, under Levels):
  - Each record is measured (leaving out its first 30 s, the blend) and moved towards the set's usual level (the middle of the records' levels), at most 8 dB. The change is spread over the 20 s after the record went on, so you can't hear it move.
  - Then the whole set is brought towards streaming level (−14), with a limiter holding peaks under −1 dB. If that would mean squashing the peaks a lot, it stays quieter instead.
  - It makes a new file, `audio/levelled.wav`; the original is never changed. "Even out levels again" redoes it after a tracklist change.
  - The screen lists what changed ("1:02:14 Artist – Title: up 3.0 dB").
  - A button switches between the original and the evened-out copy at the same place. "Share the evened-out recording (WAV)".
  - About a minute for an hour's set; the screen stays on while it works.
- **Records remembers levels:** the first time a set is evened out, each record's level against the set's usual level goes into Records (`levelDb`, `levelSets` on each track), averaged over sets. That's what the guide uses.
- Tests: 6 more (a full-scale tone reads 0 and a −20 dB one −20, gaps don't count, a quiet record in the middle is raised 6 dB with the change spread over the blend, the limiter holds peaks without clicks, the guide's words, recording files keep their levels).

### Recorder test round 2 (levels; phone mic or the 2i2; about 20 min)
Needs music with records at different volumes: play songs from the laptop, some quieter (turn the laptop volume down for one).
1. Record about 6 minutes: three songs of about 2 minutes each, tapping Now playing at each new one (pick any records). Make the middle one quieter.
2. While recording, read the lines under the meter: does the loudness line move? After about 50 s into the second song, does it say it's quieter than the last?
3. Stop, open the recording → **Even out levels**. How long did it take? What does the list of changes say?
4. Tap the Hearing button to switch between the original and the evened-out copy around the second song's start. Can you hear the change happen? Is the evened-out copy louder overall, and not squashed or distorted?
5. Share the evened-out WAV to Drive and play it on the laptop.
6. Record again picking one of the same records: in its first 50 s, does it say how loud it ran last time?

### Built (second half: set review)
- A recording's screen → **Review the set**. It needs a tracklist (Now playing taps). It takes about a minute, and the result is kept with the recording until the tracklist changes; "Review again" redoes it.
- **Each record:** its tempo in the set, measured from a stretch where it plays alone (after the blend in, before the blend out). If Records knows its tempo at 0%, the pitch it was played at ("Played at about +1.2%"). **Save … BPM to Records** stores the measured tempo as the track's exact BPM, only if it was played at 0%. "Play from here".
- **Each blend** (up to 2 minutes after the record went on):
  - A graph of how far apart the two records' beats were: green together (within 20 ms), amber, red.
  - "The beats came apart after 0:41, up to 60 ms."
  - From the two records' tempos either side: "The incoming record ran 0.3% faster than the outgoing one: about −0.3% on the incoming deck would have held it."
  - "Play the blend".
- **Records you didn't tap:** in any stretch of 3 minutes or more without a tap (8 minutes until 19 Dec), it checks the tempo every 30 s. Where it moves and stays moved, it says "? 23:40 The tempo changed here (122 → 118 BPM): a record you didn't tap?", with up to 5 records from your collection whose saved tempo fits within ±8% (closest to 0% first). Tap one to add it to the tracklist there.
- **How it works, and its limits:** the drum hits in each 6 s of the blend are stacked over one beat. One pile means together; two piles mean apart, by the gap between them. Under about 20 ms apart can't be measured from the mix. More than a fifth of a beat apart can't be told from off-beat hi-hats, so a blend that wrecks reads as "up to 100 ms". It can't tell from the mix which record was ahead; the "would have held it" advice comes from comparing their tempos either side, so a pitch change mid-blend isn't seen. After the outgoing record is faded out the graph reads "together" again.
- Not in this version: "Save fader note to Records" (notes on pairs of records), recognising records by their sound, and using each record's tempo map to tell which deck drifted.
- Tests: 5 more, with made-up click tracks (beats slipping 1 ms a beat are found coming apart at the right time and read "0.2% faster"; matched beats stay together; tempo and pitch; spotting an untapped record change and suggesting records, including at half tempo; the review is kept).

### Set review test round (needs a real vinyl set: decks and mixer)
1. Record a set of 4–5 records through the 2i2, tapping Now playing as each goes on. Let at least one blend drift on purpose.
2. Open it → Review the set. How long did it take?
3. Are the tempos right? For records with a saved BPM, is the "played at" close to where your pitch fader was?
4. For the blend you let drift: does the graph go amber/red when you heard it come apart? Is the advice the right way round?
5. Record a 10-minute stretch with two records but tap only the first. Does it find the second and suggest it?
6. Save a BPM for a record you played at 0%.

## Session 7, Editor (a): built 14 Dec 2026 (the user chose it over testing first)
Open Editor from the first screen.

### Built
- **New edit:** from a recording (the whole thing, or one track from its tracklist, up to 20 minutes) or from any sound file on the phone. The sound is copied into the edit's own project folder (Projects/<name>/audio/source.wav), so the original is never changed. MP3s and other files are turned into WAV first.
- **Finding the grid and sections:** it works out the tempo, where the beats fall and where bar 1 starts (from the bass), then splits the track into sections at the bars where the sound changes (always a multiple of 4 bars). Sections that sound alike get the same letter (A, B, A…); quiet ones are "Break", the first and last can be "Intro" and "Outro". All of this takes a few seconds.
- **The screen:** the original's sections on top, your edit below, as coloured blocks (same name, same colour). It starts as the whole track.
  - The original: tap a section, then Hear it / Add to the end / Add after the picked block; Rename, Join with the next, Split in half.
  - Your edit: tap a block to pick it; hold one and drag it to move it. ◀ Move ▶, Copy, Delete, Split (where it's playing, else in the middle), First half / Second half, Shorter / Longer, Earlier / Later (by a bar, or a beat when Snap says beat).
  - Joins: per block, quick cut / 1 beat / 1 bar / 4 bars crossfade. Fade out at the end: none / 4 / 8 / 16 bars.
  - Undo, as many steps as you like (for this visit to the screen).
  - Play the edit, or play from the picked block; the playhead moves along the strip.
- **Beat grid:** BPM ±0.1 / ±1, Half, Double, nudge ±10 ms, "the one is a beat earlier / later", Find the sections again.
- **Saving:** saves itself 1.5 s after each change (the usual safe saving, last 20 versions kept). **Export WAV** writes Exports/<name>.wav (24-bit) in your folder and opens the share sheet.
- Not in this version: changing tempo or key, keeping the key when the tempo changes, pulling out drums/vocals (stems), warp markers for records that drift, a waveform picture, and undo that survives leaving the screen.
- Tests: 5 (finding the grid and bar 1 on a made-up track with a lead-in; finding sections; blocks playing in the right order; crossfade loudness; saving and loading).

### Editor test round (phone, headphones; about 20 min)
1. Open Editor → New edit from a recording → pick a recording with a tracklist → pick one track. How long until the edit screen opened?
2. Look at the sections: do the cuts land where the music changes? Do repeats get the same letter?
3. Play the edit. Then play a section of the original from the top strip.
4. Make a short edit: Delete the intro, Copy a chorus, drag a block to a new place, set one join to "1 bar". Does each join land on the beat? Any clicks?
5. If the joins are off the beat, try the grid buttons (±0.1 BPM, ±10 ms, "the one is a beat…"). Did that fix it?
6. Undo a few times. Leave the screen and come back: is your edit still there?
7. Export WAV and share it to Drive. Play it on the laptop.
8. Make an edit from an MP3 or other file on the phone.

## Big test round results (15 Dec 2026, latest release; phone, 2i2 and hub)
- **Recorder (2i2):** all 8 work: both meters, "Good level", Now playing, Next, Marker, 30+ min with the screen off, unplugging the 2i2 (red "Sound dropped out" line, clock carries on), playback with the gap, zip export, clean WAV on the laptop. Phone mic in a quiet room says "Hardly any sound" then "No sound" (as meant).
- **Editor:** opening, playing, Hear it, undo, leaving and coming back, Export WAV, edit from an MP3 all work. Sections, repeats and joins on the beat work on what was tried but need more songs (drum machine, live drums, long or beatless intro). Grid buttons not tried. Asked for **Redo**.
- **Sampler:** chopping, Equal/Beat/Tap, By hand, two fingers at once, reopening a kit all work. Hits and the BPM need more songs. **Problems:** trimming wasn't obvious (how to trim, where the end tab is); couldn't tell if Reverse worked; didn't understand cut-off groups. Note mode and Chords not tested: Crate's own pack is only drums. New kit from a file not tried.
- **Records:** Re-read every tracklist with the phone locked: notification with progress, finished.
- Undo after leaving the Editor: "handy but not essential" (later).
- The user wants pads and synths whose sound can be changed: that's where the Sampler should head. Plan: synth pads in the Sampler next (a small first version of the Compose synth: a few starting sounds and knobs, played with Notes and Chords).
- No decks and no 2i2 to hand for now: build what can be tested on the phone with headphones.

### Fixes from that round (15 Dec, release v0.1.51)
- **Editor: Redo** next to Undo (a new change clears it).
- **Sampler, the wave:** **Big wave**: turn the phone sideways (or tap Big wave) and only the wave and its buttons show, full screen; Done or Back goes upright again. Turning the phone no longer reopens the kit. Bigger cut tabs and a labelled "◀ end" tab. **◀ Start ▶ / ◀ End ▶** nudge the picked pad's start or end by 10 ms and play it (pad A1's start and the last pad's end are the whole sound's start and end). A line shows where the picked pad starts and ends. Clearer help text.
- **Trim silence** says what it cut: "Cut 1.2 s from the start and 0.4 s from the end."
- **Reverse** plays the pad as soon as it's switched, and explains that a hit with a quiet tail plays the quiet part first.
- **Cut-off groups** renamed **"Stops each other: group"**, with a plain explanation, under **More ▸** (the pad's heading says when it's in a group).

### Test round for the fixes (phone, headphones; about 15 min)
**Editor** (first screen → Open Editor → under "Your edits", tap any edit)
1. Scroll down to the "Your edit" part. Make three changes (Delete, Copy, Move ▶). The Undo and Redo buttons are just under the "Join" and "Fade out" buttons: Undo twice, then Redo twice. Are you back where you were? Undo once, make a new change: Redo should go grey.

**Sampler** (first screen → Open Sampler → under "Your kits", tap any kit). The wave is at the top of the kit screen; the pads are further down.
2. Tap the wave on a slice to pick its pad. Under the wave: tap ◀ Start / Start ▶ a few times. Does it play each time, starting a touch earlier or later? Same with ◀ End / End ▶.
3. Turn the phone sideways: does the wave fill the screen? Drag a coloured tab at the top of the wave, and the "◀ end" tab at the bottom. Tap Done (in the buttons under the wave, just after Undo). Back upright with everything there? Then, phone upright, tap Big wave (next to Undo, under the wave).
4. Under the wave: Trim silence. Does the message say how much it cut?
5. Scroll down past the pads to "Pad A1" (the picked pad's settings). Tap Reverse on a cymbal or a long sound: does it play backwards straight away?
6. At the bottom of the pad's settings: More ▸ → tap 1. Pick another long pad, More ▸ → 1. Hit one pad, then the other: does the first stop?
## Sampler: synth pads, first version (15 Dec 2026, release v0.1.53)
The user wants pads and synths whose sound can be changed: this is the small first step, ahead of the Compose synth (plan step 6).
### Built
- Any pad, even an empty one, can play a **synth sound** instead of its slice: on the kit screen pick a pad, then **Sound: Slice / Bass / Keys / Pad / Pluck**. The pad shows a ♪. Back to **Slice** to undo it.
- Two synth knobs: **Tone** (darker ← middle → brighter) and **Character** (clean → rich: Bass and Pluck grittier, Keys more bell-like, Pad wider). Pitch, attack, release, filter, volume, pan and the Plays modes work as for slices. Each sound sets sensible attack and release when picked (Pad swells in). On Push 2: knobs 7 and 8 are Tone and Character.
- Synth pads play while held (Hold); One-shot plays a half-second note.
- **Notes and Chords** work on a synth pad: the blue pads are its home note (a C at pitch 0). "Match a record…" moves it to the record's key as with slices.
- Engine: `core/audio/src/main/cpp/synth.h` (bass: saw and a sub an octave down; keys: a bent sine; pad: three detuned saws, spread left and right; pluck: saw and square with a quick filter sweep), with anti-aliased saws and squares, a low-pass filter with its own envelope, soft drive. About −10 dB per note so chords stay clear. 3 new pad settings in the engine (12 in all) and in the kit file (`synth`, `tone`, `character`); older kits open as before.
- Checked on the build machine: each sound at the right pitch (−12 to +12), levels and no bad numbers at every Tone and Character setting; the real sampler code plays each sound on an empty pad, stops on let-go, one-shot stops by itself, a 3-note Pad chord peaks at 0.66; slice pads unchanged. Unit test: synth settings save and open.
- Not in this version: more sounds, an LFO or wobble, saving your own sounds as presets, synth pads in "Export pads as WAVs" (they're skipped), a kit with only synths (a kit still starts from a sound).

### Synth pads test results (15 Dec, v0.1.53)
- All worked well, except **Tone did nothing on Keys** ("not sure all are working fully"). Measured on the build machine: Keys didn't change at all, Pluck only a little, and a dark Pluck played two octaves up was nearly silent. Fixed (branch `claude/synth-tone`): Tone now changes how bright Keys is all through the note, widens Pluck's sweep, and every sound's filter follows the note so high notes stay clear. Brightness from darkest to brightest now: bass 0.5→5.5%, keys 6→19%, pad 2→10%, pluck 6→14% (share of sound above 1 kHz).
- The user: this first round covers the basics; iterate on everything later.

### Synth pads test round (phone, headphones; about 15 min)
**Getting there:** first screen → Open Sampler → under "Your kits", tap a kit. (No kit with Crate's own drums yet? Sampler → Sample packs and sounds → Add Crate's own drums → Make a drum kit from this pack.)
**On the kit screen**, top to bottom: the wave and its buttons, "Cut by", then "Pads" (Pads / Notes buttons, the bank buttons A B C D, the 16 pads), then the picked pad's settings starting with "Pad A1", then "Sound: Slice Bass Keys Pad Pluck".
1. Tap bank **B**, then tap an empty (dark) pad. Scroll down a little to **Sound** and tap **Bass**. You should hear a note, and the pad shows ♪. Scroll back up and hold that pad: does the note keep going until you let go?
2. Do the same with **Keys**, **Pad** and **Pluck** on other empty pads. On a synth pad, **Tone** and **Character** sit just under the Sound buttons: move them and tap the pad. Can you hear the change? Any sound you'd never use?
3. With a synth pad picked, scroll up to "Pads" and tap **Notes**: the 16 pads become notes (blue = home note). Play a tune: in tune? Tap **Chords** (just above the pads) and play again: do the chords sound good together? Tap **Pads** to go back.
4. Bank **A** for drums, bank **B** for the synth: play them one after the other quickly, and two fingers at once. Quick enough? Any crackle?
5. Press Back to the Sampler screen, then tap the kit again: are the ♪ pads and their Tone and Character still as you left them?
6. Pick a synth pad, Sound → **Slice**: does it play its slice again (or nothing, if the pad had no slice)?
## Session 8, Studio (a): layering, built 15 Dec 2026 (branch `claude/studio-a`)
The user said go after the synth pads round. Chose "audio clips first" (pad patterns next). Open Studio from the first screen.
### Built
- **Studio screen:** "New song" and your songs. A song is a project (tool "song") in `Projects/<name>/`: `project.json` (tempo, tracks, clips) and `audio/clip-1.wav…`, each clip's own copy of its sound (originals never changed). Saves itself 1.5 s after each change; last 20 versions kept.
- **Song screen:** a timeline with one lane per track (up to 8), clips as coloured blocks along a bar ruler. Tap a clip to pick it; tap an empty spot for the cursor (amber line: playing starts there, new clips go there); hold a clip and drag to move it (lands on a bar, or a beat with Snap: beat); drag to scroll; pinch or − / + Zoom.
- **Adding clips** (on the picked track, at the cursor): **An edit** (the whole edit as it plays, at its tempo), **A kit pad** (one pad's slice, as it is; tempo known if the kit was cut by Beat), **A sound file** (MP3, WAV…: its beat is found and it starts on its first downbeat, up to 10 minutes; if no clear beat, it plays as it is). The first clip with a tempo sets the song's tempo.
- **Tempo:** ±1 / ±0.1 BPM. Clips that know their tempo play faster or slower to match, like a record (a little higher or lower too). Each clip's text says how much, and warns over 8%. "Follows the song's tempo" can be turned off per clip.
- **Picked clip:** ◀ Move ▶ (a bar or beat), Copy (after itself), Delete, Repeats − / +, Track ▲ ▼, clip volume.
- **Picked track:** volume, pan, Mute, Solo, Rename, + Add a track, Delete this track. Volume, pan, mute and solo work while it plays.
- Undo / Redo (for this visit). ▶ Play / ■ Stop from the cursor; ⏮ Start. **Export WAV** writes Exports/<song>.wav (24-bit) and opens the share sheet.
- Mixer: 4-point interpolation for the speed change, equal-power pan, 2 ms fades at each pass of a clip (no clicks), soft limiting above −1 dB like the sound engine.
- Tests: 6 (saving and opening; tempo maths; hits landing on the song's beat when a 100 BPM clip plays at 120; repeats on time; a 44.1 kHz clip keeping its length; mute, solo and pan).
- Not in this version: pad patterns (next), keeping the pitch when the tempo changes (keylock), trimming a clip's start or end, EQ, reverb and delay, automation, recording into Studio (needs the 2i2), Push 2, synth pads as clips, clips from part of a recording (make an edit of it first).

### Studio test round (phone, headphones; about 20 min)
**Getting there:** first screen → **Open Studio** → **New song** → name it → **Make it**. (Later: first screen → Open Studio → tap the song under "Your songs".)
**On the song screen**, top to bottom: the timeline (bar numbers along the top, one lane per track), then ▶ Play / ⏮ Start / − Zoom / + Zoom, then Undo / Redo / Snap, then "Picked clip", then "Picked track" (with the add buttons), then "Tempo", then "Song" (Rename, Export WAV). Scroll down for the lower parts.
1. Scroll to **Picked track** → **An edit** → pick one of your edits. How long did it take? Does the clip appear in the top lane, and did the tempo (under **Tempo**) change to the edit's?
2. Scroll up and tap **▶ Play**. Does it play, with a red line moving along? Tap **■ Stop**.
3. Tap **+ Add a track** (bottom of "Picked track"). Tap an empty spot in the new, lower lane at bar 1 (left edge), then **A kit pad** → a kit → a pad. Play: do they play together, on time?
4. Pick the kit clip (tap it), then **Repeats +** a few times (under "Picked clip"). Does it loop in time with the edit?
5. Under **Tempo**, tap **+1** a few times and play. Does everything speed up together? Does the clip text say how much faster?
6. Hold a clip for a moment, then drag it along and let go. Does it land on a bar? Try **Snap: beat** and drag again.
7. Picked track: move **Track volume** and **Pan** while it plays. Try **Mute** and **Solo**.
8. Add **A sound file** (an MP3 with a clear beat). Did it find the tempo (the clip text says "Its tempo is …")? Does it line up with the others?
9. **Undo** a few times, then **Redo**. Leave the screen and come back: is the song as you left it?
10. Under **Song**: **Export WAV** → share to Drive → play it on the laptop.

## Session 9, Studio (b): pad patterns, built 15 Dec 2026 (release v0.1.59)
The user said "Start Studio part b: pad patterns".
### Built
- **A pattern** (Picked track → "A pattern", under the other add buttons): pick a kit, then tick its pads (up to 16; the first 8 are ticked). A new clip appears at the cursor: one bar, empty. It's a clip like the others: Move, Copy, Repeats, Track ▲ ▼, Delete and clip volume all work. On the timeline its hits show as small marks.
- **Pattern** section (appears under "Picked clip" while a pattern is picked): a grid, one row per pad, 16 squares per bar (16th notes; each beat's first square is brighter). Tap a square to put a hit there, tap again to take it away; drag along to do several. Tap a pad's name to hear it. Changes are heard straight away while it plays.
- **▶ Loop pattern** plays just that pattern round and round (a red square shows the step). **Length: 1 / 2 / 4 bars** (new bars start as copies of the first; **Bar 1 … Bar 4** buttons pick which bar the grid shows). **Clear bar**. **Swing** (none to 50%). **Row volume** for the picked row. **+ Pad rows** adds more pads from the same kit; **Remove row**.
- A pattern always plays at the song's tempo. A hit plays the pad's whole sound until the same pad plays again, or another pad in its "stops each other" group (open and closed hats).
- Each row's sound is a copy of the pad's slice with its settings worked in (pitch, volume, pan, reverse, filter, attack, release), the same sums as the sound engine, saved in the song's audio folder. Changing the kit later doesn't change the song: to pick up changes, remove the row and add it again.
- Undo and Redo cover every change, including taps on the grid (one drag is one undo). Saved in the song file (`pattern` in a clip); older songs open as before.
- Tests: 14 new (saving; old songs; hits on the steps; at another tempo; repeats; swing; a new hit stopping the last; ringing into the next repeat; "stops each other" groups; row volume; the same in pieces as in one go; longer bars copying; copies being separate; pad sound pitch, reverse, volume, pan, fades, filter). All 20 Studio tests pass.
- Not in this version: synth pads in patterns (they're left out of the list), louder and softer hits (accents), playing a pattern in live from the pads or Push 2, note patterns (melodies), more than 4 bars, keeping rows in step with later kit changes.

### Pad patterns test round (phone, headphones; about 20 min)
**Getting there:** first screen → **Open Studio** → tap a song under "Your songs" (or **New song** → name it → **Make it**). You need a kit: Crate's own drums are best (Sampler → Sample packs and sounds → Add Crate's own drums → Make a drum kit from this pack).
**On the song screen**, top to bottom: the timeline, then ▶ Play / ⏮ Start / Zoom, then Undo / Redo / Snap, then "Picked clip", then "Pattern" (only while a pattern is picked), then "Picked track" with the add buttons.
1. Tap an empty spot at bar 1 on a track (left edge of a lane). Scroll down to **Picked track** → **A pattern** (the button under "An edit / A kit pad / A sound file") → your drum kit → leave the ticks as they are → **OK**. Does a clip appear at bar 1, and the "Pattern" section with a grid?
2. In the grid, tap a pad's name on the left (A1, A2…): do you hear each pad?
3. Put a kick on squares 1, 5, 9, 13 (the brighter ones), a snare on 5 and 13, a hat on every second square. Tap **▶ Loop pattern** (under the grid). Does it loop in time, with a red square moving along? Add and take away hits while it loops: heard straight away?
4. Move **Swing** (under the loop button) to about 25% while it loops. Does it feel shuffled? Back to none.
5. Pick the hat row (tap its name), then move **Row volume**. Tap **■ Stop loop**.
6. Tap **Length: 1 bar** to get 2 bars. Tap **Bar 2** (just under the grid) and change a hit or two. Loop it: do both bars play?
7. Scroll up to **Picked clip** → **Repeats +** three times, then **▶ Play** at the top. Does it repeat in time? Change the song's tempo (scroll down to **Tempo**, +1 a few times): does the pattern follow?
8. If you have an edit or a sound file in the song: does the pattern play in time with it?
9. Picked clip → **Copy**, then change the copy's hits. Is the first one unchanged? (A and B patterns.)
10. **+ Pad rows** (bottom of the "Pattern" section): add another pad. **Remove row** takes the picked row away. **Undo** brings it back.
11. Leave the song and come back: is everything as you left it? Under **Song**: **Export WAV** and play it.

## Session 10, Compose (a): more synth sounds, and tunes, built 15 Dec 2026 (release v0.1.64)
The user said "Start Compose part a: more synth sounds, and patterns that play tunes and chords on synth pads". (The plan's Compose part a also names the SFZ/SoundFont instrument player: not in this part.)
### Built
- **Six more synth sounds** (`synth.h`), ten in all: **808** (a deep sine that drops in pitch at the start and dies away by itself; Character adds grit, Tone shapes it), **Organ** (stacked sines like drawbars; Character pulls out the higher ones), **Brass** (two saws, the filter swells open at the start of each note), **Strings** (three detuned saws, a slow wobble that fades in), **Lead** (a square that gets thinner with Character, a little wobble once held), **Bell** (FM at a 4:1 ratio, so it stays in tune; rings away by itself). Sampler: Sound buttons are now three rows (Slice Bass Keys Pad / Pluck 808 Organ Brass / Strings Lead Bell); each sound sets its own fades when picked. Kits keep the number as before (`synth` 0–10); older kits open as they were.
- Bass, Keys, Pad and Pluck are unchanged: checked sample for sample against the old `synth.h` on the build machine.
- Checked on the build machine: every new sound in tune (within 4 cents; the detuned ones a little spread) from −12 to +24, peaks about −7 dB or lower at every Tone and Character setting, a three-note chord under 1.0, Tone and Character audible on every sound, no bad numbers.
- **`SynthVoice.kt`** (feature/sampler): the synth's sums and the engine's way of playing a synth pad (fade in, the pad's filter, volume, pan, fade out after letting go) in plain Kotlin, so Studio can mix, loop and export tunes. It matches the engine to within 0.000001 on all ten sounds. **Change it together with synth.h.**
- **Tunes in Studio:** Picked track → **A tune** (next to "A pattern") → one of your kits' synth pads (with its settings; if the kit's Notes follow a record, the tune does too) or one of the ten sounds "as it starts". A tune is a kind of pattern clip (`pattern.tune` in the song file): Move, Copy, Repeats, Track ▲ ▼, Delete, clip volume, Length 1/2/4 bars, Bar buttons, Clear bar, Swing and ▶ Loop pattern all work as for pad patterns.
- **Tune section** (shows in place of "Pattern" while a tune is picked): a grid of 15 rows (two octaves of the note set, highest at the top; home rows blue, labelled "home") by 16 squares a bar. Tap a square for a note (**New notes: 1 / 2 / 4 / 8 / 16 squares long**), drag along a row from an empty square for a note as long as the drag, tap a note to take it away, tap a row's left end to hear it. **Chords** on: each new note plays three notes that work together (as the Sampler's Chords), the other two shown fainter. **▲ Higher / ▼ Lower** shows other notes. **Note set: bright / dark** (major or minor; notes stay where they are). **Sound…**, **Pitch − / +** (moves the whole tune a semitone, to fit a record by ear), **Tone** and **Character**. Every change is undoable and heard while it loops.
- Notes are held for their length (swing moves their start and end), then fade with the sound's release; they ring into the next repeat but stop at the clip's end. A tune always plays at the song's tempo and keeps its pitch. Each note's sound is worked out once and kept; the player works out all of them before it starts, and new notes are worked out in the background while you draw.
- Also on this branch: `claude/studio-b`'s last commit (the test checklist PDF and its generator, and pattern marks at normal zoom), which hadn't reached main. A first push of this work went to `claude/compose-a` before that was added; it can be deleted.
- Tests: 24 new (8 for the synth sounds: names, saving, in tune, safe levels, Tone, fades, 808 and Bell dying away, Lead centred; 16 for tunes: saving, old songs, a note on its step at its pitch, the note set, length, chords equal three notes, tempo, repeats, in pieces the same as in one go, ringing into the next repeat and stopping at the end, swing, longer and shorter bars, copies separate, a new sound heard straight away, every sound playing chords safely). Run on the build machine and in the cloud build: all pass, with the 20 earlier Studio tests.
- Not in this version: the SFZ/SoundFont instrument player (the plan's other half of Compose part a), louder and softer notes, changing a note's length after it's drawn (take it away and draw it again), playing a tune in live from the pads or Push 2, a piano roll (Compose part b), more than 4 bars, tunes following a record chosen in Studio (pick a kit pad whose Notes follow one, or use Pitch − / + by ear), synth sounds in "Export pads as WAVs".

### Test rounds
In `TESTING.md` (and the PDF): **A10** (the six new sounds in the Sampler, about 10 min) and **A11** (tunes and chords in Studio, about 25 min).

### Test results, 16 Dec (v0.1.64)
- **A10 (synth sounds):** all pass except step 6: Character on **Lead** "didn't seem consistent". Measured: Lead's Character did almost nothing over the first half of the slider (the square's width went 0.5 → 0.33, which barely sounds different), then the far right made it thinner but 3 dB quieter, so it felt like a volume knob. Fixed: width follows the square root of Character (0.5 → 0.1), the filter opens a little with Character, and the level makes up for the thinner wave (no drive: on a thin square it pushes the wave to one side, caught by the `leadStaysCentred` test). Lead is also 2 dB quieter overall (it was louder than the other sounds). Now loudness stays −17.9/−18.0/−18.0 dB (Character 0/0.5/1) while the share above 1 kHz goes 11% → 17% → 33%; loudest anywhere −7.0 dB (−12 to +24, every Tone and Character). Same change in `SynthVoice.kt`.
- **A11 (tunes):** steps 1–14 pass. Step 15: Swing at 50% "hard to hear". Cause: swing only moves notes starting on the 2nd and 4th square of each beat, and tune notes start 2 squares long, so a tapped tune and chords on 1/5/9/13 mostly sit where swing moves nothing. Working as built; the line under Swing now says so, and the test step says to put notes on the in-between squares. Steps 16–20 not done.
- **A9:** steps 1–4 pass, including shaking the phone.
- **New bug:** turning the phone in Studio's sequencer lost the pattern. Cause: the song screen was rebuilt on turning, and the new screen read the song file before the old one finished saving (then saved the older copy over it). Fixed: the song screen and the Editor's edit screen no longer rebuild when turned (as the kit screen already didn't), and opening a song waits for its last save.
- The rest of the pasted results (Recorder with the 2i2, Editor, Sampler, Records) are the 15 Dec round, already in "Big test round results".
- **Asked for (16 Dec):** changing the key, picking chords, and seeing what note the home note is on a piano keyboard (black and white keys). See "Ideas to look into".

## Session 11, effects pedals on Studio tracks: built 16 Dec 2026 (release v0.1.70)
The user asked for "pedal style" effects to add and remove, and chose Studio tracks first.
### Built
- **Pedals** (`feature/studio/Pedals.kt`): Echo (Time ¼ beat to 2 beats, in time with the song; Repeats; Mix; each repeat a little darker, a new time glides like tape), Reverb (Freeverb; Size small room to huge; Tone; Mix), Drive (Drive; Tone; Level: it holds the loudness where it was, measured over a third of a second, and Level sets −18 to +6 dB), Filter (darker ← off → thinner; Resonance; Wobble sweeps it up to 3 octaves once a beat, locked to the song's beat), Lo-fi (Crunch: 16 down to 4 bits; Grain: holds samples up to 16 long; Mix). Each has an on/off footswitch that fades over 10 ms, and knobs smoothed over about 20 ms, so nothing clicks.
- **On each track** (`Track.pedals`, saved in the song file as `pedals`; songs with none save as before; a pedal kind Crate doesn't know is left out). Up to 6 per track. The sound goes clips → pedals (top to bottom) → the track's volume and pan. `SongRender` keeps each pedal's memory between blocks, so it must render in order (playing and export do); the song's length now runs on until echoes and reverb die away (Echo: until the repeats are 60 dB down, up to 8 s; Reverb: 1.5 to 6.5 s). Muting a track clears its pedals' memory. ▶ Loop pattern plays through the track's pedals too.
- **Song screen:** a "Pedals" part under Picked track (after + Add a track): a card per pedal with ✓ On / Off, ▲ ▼ (order), ✕, and three sliders; "+ Add a pedal" lists the five with a line each. All undoable; heard while it plays or loops (about a quarter of a second behind, the player's buffer).
- Checked on the build machine: defaults change the sound clearly at about the same loudness (Echo +0.6 dB, Reverb +0.3, Drive +1.5, Filter +0.2, Lo-fi 0); all 8 tracks with all 5 pedals took about 2 s of work per 10 s of song (fine for a normal song on the Pixel; to watch).
- Tests: 16 new (saving, old songs, unknown pedals, off changes nothing, echo on the beat and following the tempo, reverb dying away, drive keeping the loudness and adding grit, filter both ways and off in the middle, wobble once a beat, lo-fi steps, every pedal safe at every knob setting, the same in pieces as in one go, switching on fades in, the song's end waiting for the tails). All 52 Studio tests pass on the build machine.
- Not in this version: pedals on Sampler kits or pads, on the whole song (master), or through the WARM2 FX loop (Live); shared reverb or echo between tracks; Push 2 knobs for pedals; saving your own pedal settings as presets; echo trails when switched off (it cuts straight away); more pedals (chorus, tape stop, compressor).

### Test round
In `TESTING.md` (and the PDF and the fill-in page): **A13**.

## Session 12, keys, chords and a piano view: built 16 Dec 2026 (release v0.1.75)
The user said go on 16 Dec. Decided: note names (C, D, E…, sharps on black keys) on the piano keyboard only, with the home note marked; everywhere else stays "works with" / "clashes"; no theory words.
### Built
- **Piano keyboard** (`feature/sampler/PianoView.kt`, used by both screens): two octaves from C, names on every key. The home note is blue with "home"; the note set's keys are light, the rest grey (white keys) or black; what's playing or just picked is amber. Tap a key: it becomes the home note.
- **Sampler, Notes mode:** the piano is the first thing under Pads / Notes. It shows the home note as heard (the slice's own, or the record's or picked one, plus the pad's Pitch). Tapping a key moves the pads there (the note set stays bright or dark) and plays the new home note; saved in the kit as `matchKey` with `homePicked: true` (older kits open as before; Match a record… replaces a pick and Off goes back to the slice's own). If the slice's note couldn't be heard, the piano shows no home note and a tap says why. Pads held on the phone or Push 2 light their keys.
- **Studio, Tune:** the piano is at the top of Tune. The home note is the tune's Pitch (a synth's home is a C at pitch 0), so tapping a key moves Pitch the short way (at most 6 semitones; kept in −24 to +24): every note moves together and keeps its place on the grid; undoable. Rows tapped and notes drawn flash their keys; while it plays or loops, the keys at the red line light up.
- **Chord shapes** (`Notes.SHAPES`), all built from note-set steps so they always work together: **3 notes** (the old one), **4 notes** (one more on top), **Open** (spread wide, over an octave), **2 notes**. The Chords button cycles off → 3 notes → 4 notes → Open → 2 notes → off, in the Sampler (for all note pads; not saved, as before; Push 2's Scale switches chords on/off with the last shape) and in Studio (each new note keeps the shape it was drawn with, saved as `shape` on the note; old notes read as 3 notes, and a 3-note chord saves as before).
- Engine: note ids 256 → 336 (4 per cell for 4-note chords, plus a preview cell for hearing a picked home note).
- Tests: 9 new in the Sampler (`KeysTest`: the old chord unchanged, every shape in the note set, shape sizes and fallback, note sets, names and black keys, the home note from a pick or the slice, moving the short way, piano places, the kit saving a pick) and 5 new in Studio (`TuneTest`: shapes save and old notes stay 3-note chords, each shape equals its notes together, every sound safe with every shape, home follows Pitch, picking a home note moves every note together by the right amount). Run in the cloud build.
- Known: if a pad's own Pitch is moved while its Notes follow a record, the home note moves off the record's (as before this session); the piano now shows it. Chords on/off and the shape aren't saved in kits (as before).
- Not in this version: changing an already drawn note's chord (take it away and draw it again), the piano in Pads mode, a piano under Records' tracks, chord names (by decision), playing the piano keys as an instrument.

### Test round
In `TESTING.md` (and the PDF and the fill-in page): **A14**.

## Session 13, the new look and the radio show builder: built 16 Dec 2026 (release v0.1.85)
The user said go on 16 Dec, from `docs/next-build-prompt.md`: part 1 a new look (look 1 "Tidy dark" with look 2's round knobs), part 2 the radio show builder. Both built, one after the other, on `claude/new-look`; every cloud build passes. The user said go: released as v0.1.85 on 16 Dec.

### Part 1, the new look: built
- **One place for the look:** new module `core/ui`. Colours in `core/ui/res/values/colors.xml` (read by the theme and by `Look.kt`), the theme `Theme.Crate` (buttons, dialogs, progress bars), and `Look.kt` (colours, text sizes, spacing, corner sizes, pad and piano colours, lane colours). `Ui.kt` (moved from the Recorder) builds every screen's parts: page, title, heading, cards, help lines (one size), buttons, big buttons, choices (one row of joined buttons, the picked one filled), panels, knobs. Every screen uses it: first screen, Records, Recorder, Sampler, Editor, Studio, Gear tests, bug report.
- **Cards:** a heading starts a card and the views after it go into it, so screens kept their order. A card with nothing showing hides itself.
- **Knobs** (`KnobView`): amber arc, pointer, name under it; drag up or right to turn it up; the value shows bigger in amber while turning; double tap goes back to the starting value; it sticks for a moment at the starting value. 56 dp. **Sliders that became knobs:** Sampler Pitch, Volume, Pan, Filter, Attack (fade in), Release (fade out), Tone, Character; Studio Clip volume, Track volume, Pan, Swing, Row volume, Tone, Character and every pedal's knobs. The Cut by Hits fewer/more slider stays a slider (not a sound setting).
- Pads: home pads glow blue, held pads glow amber. The red Bug button moved to the top right. Choices show the picked one filled instead of a ✓. Names, buttons and their order unchanged; older songs, kits and files untouched.
- A throwaway branch `claude/look-shots` (pictures from a test render) is still on GitHub: it can be deleted.

### Part 2, the radio show builder: built
Decided with the user: play the music straight from the recordings (no copies), measure the delay by saying "ta" along to clicks, and start it from Studio → New show.
- **New show** (Studio's first screen, next to New song): a song with show settings and two tracks, Music and Voice. Shows say "Show" instead of a tempo in the list, have no Tempo card, and the ruler shows minutes:seconds.
- **+ Add recordings:** a ticked list of every recording (the whole of it, and each track of its tracklist, from its start to the next track's start). Uses the evened-out copy if there is one. Clips point at the recording in place (`rec:<folder>/<file>`, with a start frame); nothing is copied, and the recording isn't listed as the show's own audio.
- **Crossfades:** the music clips go end to end, each crossing into the next over the Crossfade knob (suggested 8 s; never more than a third of the shorter one), with equal-power curves so the loudness stays steady. The last one fades out over the crossfade. "Line them up again" redoes it (also done when the knob turns). Darker wedges on the timeline show the fades.
- **● Record a link:** plays the show from the cursor (without the Voice track) and records the phone's own mic (even with the 2i2 plugged in) into a new WAV in the show's audio folder, written as it records. Its place comes from the phone's own timestamps for the speaker and the mic, less the measured delay. Recording past the end of the music works.
- **Measure the delay:** 8 clicks a second apart; you say "ta" along; it finds the "ta"s and keeps the middle difference (needs 5 or more, close together). Kept in the app's settings (same phone and headphones), not per show.
- **Music dips under the voice:** when the Voice track is louder than about −34 dB (listening 0.15 s ahead), the music goes down by Music dips (suggested 12 dB) over a quarter of a second, and back up over Back up (suggested 1.5 s) once the voice has been quiet for half a second. Dips and Back up are heard while it plays. In playing and in Export WAV.
- **Takes:** recording over a link keeps the old one (greyed out, not played, nothing deleted). "Use the next take" goes through the takes of the picked link.
- Files: `feature/studio/Show.kt` (settings, line-up, takes, ducker, delay finder), `LiveTake.kt` (play and record together), changes in `Song.kt` (clip start frame, fades, off; saved only when set, so songs save exactly as before), `SongStore.kt`, `SongActivity.kt` (Show card), `StudioActivity.kt`, `StudioViews.kt`.
- Tests: 12 new (`ShowTest`): old songs save as before; settings and clip fields round trip; end-to-end line-up with crossfades; shorter crossfade for short recordings; equal-power loudness; a track from a recording starts at its place; the music dips by the dip and comes back; the same in pieces as whole; older takes silent; takes swap; the delay test finds a 150 ms delay with a missed "ta"; and says when it heard nothing. Run in the cloud build.
- Not in this version: the 2i2 as the mic, levelling the finished show for streaming, Mixcloud upload, hearing the dip live while recording a link, moving a link by hand finer than the timeline's snap.

### Test rounds
In `TESTING.md` (and the PDF and the fill-in page): **A15** (the new look) and **A16** (radio show builder).

## Session 14, publishing a show to Mixcloud: built 16 Dec 2026 (release v0.1.92)
The user said "Finish the show" on 16 Dec. Decided with the user: shows go up **private** (unlisted); you make them public on Mixcloud.
### Built
- **Publish to Mixcloud…** (Studio → a show → Show card, under Use the next take) opens the Publish screen: Mixcloud page (name, description, tags up to 5, picture), Tracklist, MP3, Upload.
- **Tracklist** from the recordings' own Now playing lines, for the stretch of each recording the show plays (a track playing as a piece starts is listed at the piece's start; a line within 5 s of its end is left out). Times in whole seconds into the show.
- **Rules check** (Mixcloud's licences, from CLAUDE.md): at most 3 tracks from one album (by record name), at most 2 in a row; no song titles in the name or description; a show with no tracklist says so. Shown as amber lines; uploading is still allowed after "Upload anyway?" (it's private).
- **MP3:** the whole show rendered twice: once to measure, once to write, brought to streaming loudness (−14, the Recorder's `Leveller` with no parts, so one make-up gain, and its `Limiter` at −1 dB). 320 kbps CBR, joint stereo, LAME quality 5, by **jump3r** (LAME in Java, LGPL; Maven `de.sciss:jump3r:1.0.5`; its `LameEncoder` needs javax.sound, so `Mp3Writer` wires the encoder itself). On a desktop it encodes about 20× real time; on the phone expect several minutes an hour. Written as `Exports/<show>.mp3.part` then renamed; Stop keeps the old MP3.
- **Upload:** a Mixcloud **personal access token** (Read and write, made on mixcloud.com/developers), kept scrambled with `TokenVault` (entry "mixcloud"), never logged. The token is checked first with `GET api.mixcloud.com/me/`, then a fresh MP3 is made, then one streamed multipart POST to `https://upload-api.mixcloud.com/` with `Authorization: Bearer`: mp3, name, description (1000 max), tags-X-tag, picture (10 MB max), sections-X-artist/song/start_time, `unlisted=1`. The answer's key gives the show's address (Open it on Mixcloud). Rate limits and a refused token are explained in plain words. Facts from Mixcloud's developer page (read 16 Dec 2026).
- The Mixcloud page details (name, description, tags, picture, last upload) are kept per show in the app's settings, not in the show's file (so the song screen can't save over them). The picture stays where it is on the phone.
- Tests: 7 new (`PublishTest`): an MP3 of the right size starting with an MP3 frame; the tracklist across two recordings; a track starting at a piece's start listed once; the rules check; the upload body's exact length; the upload fields (private, tags, tracklist); Mixcloud's answers. Run in the cloud build.
- Not in this version: chapters for the voice links, scheduling (Mixcloud Pro only), uploading in the background with the screen off, editing a show after upload, the 2i2 as the mic.
### Test round
In `TESTING.md` (and the PDF and the fill-in page): **A17**.

## Session 15, your records as tracks: built 16 Dec 2026 (release v0.1.98)
The user said go on 16 Dec ("Your records as tracks", export only, a first version). Stems and a proper Rekordbox USB come later, not in this build. The user said go: released as v0.1.98 on 17 Dec.
### Checked first: a tagged AIFF opens with its tags
Before the screen was built, the new code made a 20 s AIFF, FLAC and MP3 with artist, title, album, album artist, year, BPM, a comment and a 600×600 cover. All three were read back with four desktop tag readers: ffprobe (ffmpeg, used by mpv and many players), TagLib (used by VLC, Strawberry, Clementine), mutagen and ExifTool. Every field and the cover showed in all three, including non-English letters. `flac -t` passed, and a minute of FLAC decoded by ffmpeg was identical, sample for sample, to what went in. The sample AIFF was sent to the user to open on a computer (not yet confirmed in Rekordbox).
### Built
- **Where:** a recording's screen → Share and export → **Save as tracks…** (first button there; Open Crate (your recordings) → a recording, or Recorder → Open it). New screen `TracksActivity`.
- **Cuts** (`TrackSplit.kt`): one track per Now playing line (records, tracks, typed lines; markers and dropouts don't cut). The first track starts at the very beginning of the recording; each other one at its tap; each runs to the next one's start, the last to the end. Each box shows its start → end, length, the record and year, and where its cut is.
- **Moving a cut by ear:** ◀ 1 s / ◀ 0.1 / 0.1 ▶ / 1 s ▶ move it (and play the new start); ▶ Before plays the 4 s up to the cut, ▶ After the 4 s from it. A cut can't pass its neighbours (2 s kept). Moves are kept with the recording as `cutMs` on its tracklist line (saved only when moved, so recordings save as before); the tracklist's own times don't change (levels, set review and Mixcloud tracklists use the taps).
- **Clean ends:** a 10 ms fade in and 50 ms fade out on every file. **Trim** (on by default): looks 30 s in from each end, at the loudness every 10 ms, for where the music holds (40 of 50 windows within 35 dB of the track's loud level); a needle thump, crackle or a lift click is too short to count, and the quiet around them is left out. A track with music right at its ends (a cut in the mix) is left alone; a quiet intro 25 dB under the rest is kept.
- **Levels:** "Use the evened-out levels" (on if the recording has been evened out) uses `audio/levelled.wav`, which has the same timing. The preview buttons play whichever is picked.
- **Formats** (picked format remembered): **AIFF** (default; 24-bit, the recording's 48 kHz, an "ID3 " chunk at the end), **FLAC** (24-bit; Crate's own small encoder: fixed predictors with Rice coding and the best of four stereo modes per block, checksum and length filled in at the end; about 60–85% of the AIFF's size), **MP3 320k** (LAME/jump3r, an ID3 tag in front). The MP3 encoder (`Mp3Writer`) moved from Studio to the Recorder module so both use it.
- **Inside each file:** artist and title (typed lines split at " – "), album (the record), album artist (the record's artist), year (Discogs), BPM (the one you tapped, typed or Listened to in Records, as a whole number as the tag standards want; looked-up BPMs are left out), a comment "From my vinyl, side A1", and the record's cover. ID3 v2.3 for AIFF and MP3 (what Rekordbox, CDJs, Windows and iTunes read), Vorbis comments and a picture block for FLAC. No key (keys are never named).
- **Covers:** Records now keeps each record's cover address from the Discogs import (`coverUrl`, saved only when known). Records imported before this ask Discogs for the release's main picture once (with the token) and remember it. Pictures are kept in `Records/covers/<release>.jpg` so each is fetched once; no internet or no picture just means "no cover". Short waits, so a missing cover never holds the saving up for long.
- **Files:** `Exports/<recording name>/Artist – Title.aiff` (.flac, .mp3); the same name twice gets " (2)". Each is written as `….part` and renamed when complete, replacing a file with the same name. ■ Stop keeps finished files and drops the one being made. Saved lists each file with BPM, year, cover ✓, trimming and size. **Share all (to Drive…)** shares every file just saved.
- **Mixcloud's rules** (3 per album, 2 in a row, no song titles in the name) are about uploads, so they aren't applied here: these files are for the user's own use.
- The recording itself is only read.
- Tests: 11 new in the Recorder (`TracksTest`: cuts from the taps, moved cuts kept and used, cuts can't pass each other, names for each kind of line and safe file names, the needle drop and lift trimmed, a mid-mix cut left alone, a quiet intro kept, an AIFF that has the recording's exact samples in the middle with fades and its tag, the ID3 tag's every frame, a FLAC with the right length, checksum and details, an MP3 starting with its tag) and 1 in Records (cover addresses). All 11 Recorder tests also run and pass on the build machine with a plain Kotlin compiler.
- Speed on the build machine: FLAC about 25× real time; on the phone expect AIFF quickest, FLAC and MP3 a few minutes for an hour's set (to measure in A18).
- Not in this version: stems; a Rekordbox USB (its database); key in the tags; WAV as a format; 44.1 kHz copies; cue points; splitting a side without a tracklist; moving the last track's end by hand (trim does it); saving in the background with the screen off.
### Test round
In `TESTING.md` (and the PDF and the fill-in page): **A18**.

## Session 16, stems (research and a first trial) and sliding between pads: built 17 Dec 2026 (release v0.1.107)
The user said go on 17 Dec (two parts: stems research and a bare trial; sliding between pads in Notes mode). After the research, the user picked Demucs v4 "htdemucs" at 174 MB (asked before building).

### Stems research (17 Dec)
**The question:** can the Pixel 10 split a song from a recording into drums, bass, vocals and the rest; how long does it take; how good is it? Stems are the base for stem DJing on Push 2, "What's playing here?" and remixing in Studio.

**Free models that run offline:**
- **Demucs v4 "htdemucs" (Meta), chosen.** 4 stems (drums, bass, other, vocals). Code MIT; the weights are labelled MIT on Meta's model page, though some people say the v3/v4 weights may be research-only (CC BY-NC); either way fine for personal use. No account, no server. About 42 million numbers: 174 MB as a phone-ready file (fp32). Quality: the best of the free 4-stem models that a phone can run (about 9 dB "SDR" on the standard test set: drums and bass usually very clean, vocals good, "other" the weakest, with some bleed). The "fine-tuned" version (htdemucs_ft) is a little better but 4 models in one, so 4× slower: not for a phone.
- **SCNet** (MIT): about as good, a bit faster (Demixr's own test: 25% faster on the CPU, 0.34 dB better on average, bass 0.74 dB worse). Only third-party phone conversions exist, on Hugging Face, which this cloud session can't reach, so it couldn't be checked. A candidate for later if Demucs is too slow.
- **Spleeter** (Deezer, MIT): small and fast but clearly worse (about 6 dB): older, "watery" stems.
- **Open-Unmix** (MIT code): umxhq is clearly worse (about 5–6 dB); the better umxl's weights are non-commercial.
- **Newer "RoFormer" models** (BS-RoFormer, Mel-RoFormer): the best quality (10+ dB) but large and slow; not for a phone.

**How it runs on the Pixel:** ONNX Runtime (Microsoft, MIT) on the phone's processor (CPU), from Kotlin. The spectrum in and out (STFT) is done by Crate's own code, because ONNX has no inverse STFT; only the network runs in ONNX Runtime. The phone's graphics chip (via ExecuTorch and Vulkan, as the Demixr app does) might be quicker, but it's harder to set up and untested on Tensor G5; left for later.

**Checked in the cloud (17 Dec):**
- `.github/workflows/stems-model.yml` (runs on GitHub's builders, which can reach Meta's file host) turns htdemucs into `htdemucs.onnx` with `tools/stems/export_htdemucs.py`, checks it against the real Demucs, and puts it on the release `stems-model-1` with `model.json` (size and SHA-256 fingerprint). It never replaces a published file unless run by hand with "replace".
- One 7.8 s piece: ONNX file + Crate's steps vs Demucs itself: 78 dB apart (the same). A whole 20 s test song, pieces joined as Demucs does: 82–92 dB apart per stem (the same to the ear).
- Crate's own Kotlin code (`StemsCore.kt`, `StemsNet.kt`) with the real model and ONNX Runtime's Java library, on the build machine: 120–134 dB from the Python steps (identical), with ONNX Runtime 1.32 and 1.22.
- Speed on a cloud machine (4 cores, x86): about 3 s per 7.8 s piece, so 20 s of sound in 12 s; a 5-minute track would take about 2½ minutes there.

**Guess for the Pixel 10 (to measure in A19):** 3–8 minutes for a 5-minute track with 4 cores; the phone gets warm; battery use noticeable but not alarming (best plugged in). Memory: about 100 MB of the app's own memory plus about 250 MB for ONNX Runtime and the model while splitting.

**Download, not in the app:** the model is fetched once from `github.com/ahurstwilson/crate/releases/download/stems-model-1/` (a pre-release, so it never becomes the "latest" app release) into `Models/` in the Crate folder, checked against its fingerprint. The app itself grows about 7 MB for ONNX Runtime: version 1.22 (the newest, 1.32, is twice the size for the same result), with native code packed in the APK (`useLegacyPackaging`). Before this change the APK was 9.5 MB.

**If the phone isn't good enough:** the next best way that sends nothing anywhere is splitting at home on a computer with the free Demucs and putting the stems in the Crate folder; the work laptop rules that out, so the phone is tried first. Then: SCNet (a little faster), the phone's graphics chip, or a smaller file (fp16, 87 MB; same sound, may be slower on the CPU).

### Part 1, the stems trial: built
- **Where:** a recording's screen → Share and export → **Split into stems…** (second button, under Save as tracks…). New screen `StemsActivity`.
- **Pick:** one track from the tracklist (the same cuts as Save as tracks, including moved cuts), or with no tracklist a stretch (start moved by 10 s / 1 min, 30 s / 1 min / 3 min / 5 min long).
- **Cores:** 2 / 4 / 6 at first, to compare; since 19 Dec always 4 (6 was barely quicker and warmer).
- **Steps (`StemsJob`):** the stretch is read from the original recording (never the evened-out copy; the recording is only read), changed from 48 kHz to 44.1 kHz (Demucs's rate; windowed-sinc, 32 taps a side, checked to be clean: more than 60 dB) into a scratch file; levelled as Demucs does; cut into 7.8 s pieces overlapping by a quarter (a short last piece is centred with the sound before it, as Demucs does); each piece: spectrum → network → back to sound; pieces joined with triangle weights; each stem changed back to the recording's rate and saved as a 24-bit WAV, written as `.part` and renamed: `Exports/<recording>/stems/<Artist – Title>/drums.wav, bass.wav, other.wav, vocals.wav` (a stretch: `stems/Stretch 0-30 to 1-30/`).
- **While it runs:** progress by piece, time left (from the pieces so far), time so far and the phone's temperature; the screen stays on; ■ Stop (nothing saved for that track); turning the phone doesn't restart the screen.
- **When done:** "Done in … for … of music (…× the track's length)", temperatures before, after and warmest.
- **Listening:** Drums / Bass / Vocals / Other / All four / Original, switching while it plays keeps the place (`StemsPlayer` mixes the files in step); ▶ Play / Pause, ◀ 10 s / 10 s ▶, a bar. A track split earlier can be heard straight away.
- **Trials log (for bug reports):** `TrialLog` (core/bugreport) keeps the last 300 lines in the app's files; every bug report now has `trials.txt`. Each split adds a line: the track, length, cores, time taken (and the split part alone), pieces, and the phone's temperature, heat state and battery before and after, and the warmest. Also in the log (tag CrateStems), piece by piece.
- Tests: 7 new (`StemsTest`): the FFT against a slow sum; the spectrum and the inverse against numbers from the Python steps; pieces joining back into the whole track; Stop; rate change keeps the sound and timing (and is the same in any block size). All run on the build machine with a plain Kotlin compiler too.
- Not in this version: splitting in the background with the screen off; several tracks in one go; stems in the Sampler, Studio or Push 2; the phone's graphics chip; 6 stems (guitar, piano).

### Timings to check in testing (A19)
- Time for a ~5-minute track at 4 cores (and the "×" figure), then 6 and 2 cores.
- Phone temperature before and after, and how warm it feels; "heat state" if it says warm or hot (Android slows the phone down then).
- Battery used per track.
- How clean each stem sounds (out of 5), and whether All four sounds like the original.
- All of it comes back in a bug report's `trials.txt`.

### Part 2, sliding between pads: built
- **Sampler → a kit → Notes:** a finger sliding onto another pad lets go of the old note and plays the new one (with Chords, the chord). Each finger works on its own; a pad another finger holds isn't cut off or played twice; off the grid the note stops, coming back on plays. A finger stays on its pad until it's 8 dp past the edge, so resting on a border doesn't flicker. Pads light as they play.
- **Pads mode is unchanged** (drums are easy to set off by accident).
- `PadSlides.kt` (which pad each finger is on) and `PadGridView.noteTouch`. Tests: 5 new (`PadSlidesTest`).

### Test rounds
In `TESTING.md` (and the PDF and the fill-in page, with drawings): **A19** (stems trial) and **A20** (sliding between pads).

## Ideas to look into (not planned yet)
- **A record dropped in over another, then taken out (22 Dec, the user's set):** A never stops: B is played over the top, blended, then mixed out, and A carries on. The tracklist is a straight line (each line ends the one before), so it can't say "back to A". Today: add A again where B goes out (set review then has blends A→B and B→A; Save as tracks makes A two files; the Mixcloud tracklist lists A twice). Idea: mark B as "over the top" (its start and where it went out) so that set review, levels and Save as tracks understand (A as one file, B as its own). Needs the user's go.
- **Marking records without stopping to tap (22 Dec, the user):** tapping Now playing… while mixing isn't practical (quick blends, busy hands). Today: record with no taps, then add each record afterwards (the recording's bar, ±10 s, Add what's playing here…). Ideas: (1) a marker line can be turned into a record afterwards ("Change to a record…"; today a marker only takes text), so one tap of Marker (or a Push 2 button) during the set is enough; (2) set review finding the record changes by itself in a recording with no taps, and offering each as a line to name. A saved BPM isn't needed before recording (set review measures the tempo; it's only for "played at" and the suggestions). Needs the user's go.
- **Push 2 for the wave and editing (21 Dec, the user asked):** load a sound and edit it from Push 2. Two steps: (1) Push 2 edits what the phone shows: knobs move the picked cut, the start and end, zoom and scroll; buttons pick the slice, undo, cut by hits/beat, play (MIDI only, no USB prompt; small). (2) The wave on Push 2's own screen (960×160, sent over USB as pictures, Ableton's documented display interface; needs Android's USB permission once; the plan's "Push 2 screen" extra; bigger). **The user prefers Push 2 for this ("more tactile and greater control").** Start with step 1. Needs the user's go.
- **Sleeve Audio's Disco Prep (21 Dec, the user shared sleeveaudio.com):** a £29 desktop app (Mac and Windows only, so not for the work laptop) for DJ edits of old records: locks drifting records to a steady grid ("keep groove": bar starts only; or every beat), stems with a level per stem (and muting a vocal word), cut and join on the beat, DJ intros and outros of 4/8/16/32 bars, loudness mastering, vinyl rip clean-up, batch, and grids and cues for rekordbox and the like. All on the computer, nothing uploaded. Its makers also sell an audio-to-MIDI tool. Ideas it gives Crate: warping a record to a steady grid (fixes the Editor's drift on live drums, and Stem DJing needs it); stem levels in the Editor; a DJ intro/outro maker; crackle clean-up; grids/cues with the CDJ USB. **The user likes all five (21 Dec).** Suggested order: 1 lock a record to a steady beat (Editor; Stem DJing needs it), 2 stem levels, 3 DJ intro/outro maker, 4 crackle clean-up, 5 grids and cues on the CDJ USB. Each needs the user's go.
- **Your records as tracks, then stems, then a USB for CDJs (16 Dec, the user's direction):** after reading Digital DJ Tips' "Music File Formats For DJs" (320k MP3 / 256k AAC fine for most DJs; lossless for sampling; WAV holds no track details; never convert lossy to lossless). The user wants to **create and export** first: split a Recorder recording at its Now playing lines and save each track as its own file with the track details inside (artist, title, record, BPM, key where known), lossless and/or 320k MP3, the evened-out copy if there is one. Later: **stem splitting** (see "Stem DJing" above), then **a USB for CDJs** (plain folders, formats CDJs read: MP3, AIFF, WAV, and FLAC/ALAC on newer players; Rekordbox's own database is out of reach, so expect folder browsing only). Also noted: Crate doesn't read AIFF yet (the Sampler leaves AIFF out of packs) or track details inside files. DJing from files inside Crate (one USB deck through the 2i2 into the WARM2, two decks needing a 4-output box) is not wanted first. **First part built as Session 15 (16 Dec): Save as tracks (AIFF, FLAC, MP3 320k).** Stems: a first trial built in Session 16 (17 Dec). The CDJ USB still needs the user's go.
- **Sorting through big sample packs (16 Dec, the user asked; "keep an eye" on it, not started):** a pack with hundreds of sounds is too many to choose from. Suggested first version: **Sort through** (pick a kind; Crate plays the sounds one at a time; big buttons ★ Keep / Hide / Skip, moving straight on), lists then show only your ★ sounds (Show all to see the rest), Make a drum kit uses ★ sounds first, Hide never deletes the file (Un-hide list), and a separate Delete this pack for space. Later, if names aren't enough: listening-based sorting (the "other" pile into short hits / long sounds / loops, kicks low to high, near-copies grouped, loops' BPM and "works with" a record). Today import already files sounds into 15 kinds by file and folder names, with Kind: and search on the Sounds screen. Needs the user's go.
- **A design library page, and choosing your own look (16 Dec, noted by the user for later):** a reference page showing the look's parts (colours, text sizes, buttons, cards, knobs, pads, piano) so changes can be talked about by name; later perhaps settings to change the accent colour, light or dark, and pad colours. The look is kept in one place (`core/ui`: `colors.xml`, `Look.kt`, `Ui.kt`) so this can be added. Needs the user's go.
- **How the app looks (16 Dec, the user asked for design options):** a canvas with three looks, each on the Sampler in Notes mode and a Studio tune: 1 Tidy dark (today's look, grouped into cards), 2 Hardware (black panel, glowing pads, knobs, amber display strip), 3 Big and calm (light, big type, less on show, the rest under More). https://claude.ai/artifact/BQh6hq1Exd22Nk5Z3RbBWs (slug 544a346d-416d-4e37-ad1c-8ba39c46933c). **Picked (16 Dec): a middle way: look 1's general look (dark, cards, joined-button choices, its colours) with look 2's round knobs.** The prompt for the next session (the new look, then the radio show builder, with a design library noted for later) is `docs/next-build-prompt.md`.
- **Sliding between pads (16 Dec, the user asked):** today a pad only sees a finger land and lift (`PadGridView`, no move handling), so sliding does nothing. Suggested: in Notes mode, sliding onto another pad lets go of the old note and plays the new one (run up and down the notes); in Pads mode, keep it off at first (drums are easy to trigger by accident), or make it a choice. Small; fits a fixes round. **Built in Session 16 (17 Dec), Notes mode only; Pads mode unchanged.**
- **Stem DJing on Push 2 (16 Dec, the user's idea):** instead of two decks, each song is split into its stems (drums, bass, vocals, the rest) and its sections, laid out as a row on the 8×8 grid; you start and stop stems in time, and the next song is the next row. Everything plays at one tempo (each song stretched to it, keeping its pitch); starts wait for the next bar or phrase, so it's always in time and beatmatching by ear isn't needed. Pieces that exist: beat grid and sections (Editor), playing clips at the song's tempo (Studio), "works with / clashes" keys (Records), pedals. New: stems on the phone (the big unknown: which model, how long per song, how clean; done ahead of time), keeping pitch when the tempo changes (keylock), the launch grid, Push 2 mapping. Suggested start: research stems on the Pixel first, then a small on-screen version with two songs. **Research done and a stems trial built in Session 16 (17 Dec): Demucs htdemucs on the phone; timings to come from A19.** Also discussed for normal DJing: the 2i2's headphones play the same as its outputs, so cueing needs the WARM2 (one phone deck plus a turntable) or a 4-output interface later. Needs the user's go.
- **Radio show builder (16 Dec, the user asked; built as Session 13 part 2):** tick vinyl recordings from a list and the app lines them up; record your voice with the phone straight onto a second track; the music levels itself down when you talk. This is the plan's Studio "show mode" (Session 10 (b) in the plan: line up tracks that crossfade, a voice lane with retakes, automatic ducking because the voice has its own track, levelled for streaming, then Mixcloud). Pieces that exist: Recorder recordings with tracklists, Even out levels, Studio tracks and clips, Export WAV. Needs: picking several recordings (or tracks from their tracklists) with ticks and laying them end to end, crossfades, recording into Studio (phone mic now, the 2i2 later; measure the recording delay once), and ducking. Needs the user's go.
- **Effects pedals (16 Dec, the user asked; built as Session 11 on Studio tracks):** "pedal style" effects you can add and remove. Idea: a pedalboard (a row of pedals you add, take away, reorder and switch on or off, each with 2–3 knobs) on a Studio track and on a kit, saved in the project, heard live and in the export; the same pedals later on the WARM2 FX loop in Live (the plan already has echo, dub delay, reverb, filter, bitcrush, tape stop and build there, and shared reverb, delay and per-track EQ in Studio). First pedals suggested: Echo (in time with the tempo), Reverb, Drive, Filter, Lo-fi. Write the effects once in C++ and use the same code for Studio's export, rather than a second Kotlin copy as with the synth. Needs the user's go and their pick of where first.
- Visual summary of the 16 Dec fixes: https://claude.ai/artifact/2AU3sE1BW9MoJeMndBNZGp (slug 096b809c-293b-4b51-bf60-539a35ab9cbd), from `docs/fixes-16-dec.html`.
- **Keys, chords and a piano view (16 Dec):** built as Session 12 (see above).
- **"What's playing here?" (15 Dec):** pick part of a song (a slice, an edit section or a Studio clip) and the app works out the note or chord, then shows how to play it: the pads to press in Notes mode (lit up), or guitar tab (which string, which fret). Likely order: single notes first (bassline, melody), then chords, then guitar tab. Works best on a part without drums or vocals on top; stem splitting (plan, Crate library) would help. Must allow for records played faster or slower (Studio and the Sampler know by how much). No theory words on screen. **The user said: research it once pad patterns are tested.**

## Session 4 notes from the start (11 Dec)
- Drive backup: decided 11 Dec: share by hand first (a Share/Export button for a recording or a zip, as bug reports do now). Automatic backup on Wi-Fi, which needs a one-time Google Cloud sign-in set up by the user, comes later.
- Session 2 is still open and also changes the audio engine (`core/audio`): pull main first, and keep changes there small.
- The WARM2 and decks are lent out: first tests can record the laptop through the 2i2 (cable: 3.5 mm stereo to 2 × 6.35 mm mono jack, which the user has), other apps, or the phone mic.

## Session 3 brief (the user said go on 10 Dec 2026)
Started early, alongside Session 2: the Session 2 tests left need the cables, the Push 2 or somewhere sound can be played, and Records needs no audio. Session 2 stays open for those test results; Session 3 runs in its own session.
- Straight into the app. Discogs personal token entered in the app's settings and stored encrypted (never in the repo or chat).
- Import the whole collection (the user has no Discogs folders, notes or BPMs), with tracklists per side.
- Tap BPM, pitch guide for the AT-LP140XPs (±8/16/24), 33/45 tricks, beatmatching trainer.
- Key help: "works with / clashes" plus suggestions such as "these 5 records go well next". Keys come later from recordings; until then suggestions can only use BPM.
- Everything in Records is silent, so it can be tested in the office.

## Decisions for Session 3 (Records)
1. Records: decided 10 Dec, straight into the app (no web tool first).
2. Discogs folders and notes: answered 10 Dec. The user has no folders, notes or BPMs in Discogs, so Records starts from scratch: import the whole collection and tap BPMs in the app.
3. Key help: answered 10 Dec. Yes to suggestions, such as "these 5 records go well next", as well as works / clashes.

## Checks the user is doing
- Spotify screen-recording test
- WARM2 manual, page 14 (Claude couldn't open the manual: ecler.com and manualslib.com are blocked by this cloud session's network. From search snippets only: per-channel send level with a PRE/POST switch, RCA send and return at 0 dBV, and the return can go into RETURN or any LINE input, which suggests it's mixed in alongside the dry sound rather than replacing it. Confirm on the mixer tonight. User confirmed 10 Dec: each channel has its own send level dial and its own return level dial. So the return is set per channel. Still to check tonight: whether the dry sound stays when the send is fully up, i.e. whether the effect is added in parallel.) (is the FX loop parallel or an insert?) and channel switching
- Trying Crate Chopper
- Discogs personal access token: done (the user keeps it; it goes into the app's settings, never the repo)
- Signed in to GitHub in Chrome on the Pixel: done
- Repository is public (noticed in Session 1). Fine for installs; make it private if the plan and code shouldn't be visible.

## Note for Session 1
The work laptop has no git or GitHub CLI. Preferred route: run the build sessions in Claude Code on the web, working on a private GitHub repo, so nothing is installed on the laptop.
