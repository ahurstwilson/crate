# Crate: project notes

Read this first in every session, then STATUS.md.

## What this is
A personal Android music app for one user. Six tools on a shared base:
Records, Recorder, Sampler, Editor, Studio (with recording, compose and show modes), Live.
Shared parts: Crate library, audio engine, Push 2 support, record list, Publish (Mixcloud), Google Drive backup, Ableton Link (later).

The full plan, with mock-ups and the build order, is `plan.html`. It's published at
https://claude.ai/artifact/6gPTqmQARar92uYuf77wVg (slug 2dfd8b23-2700-4062-9f4b-6cb272c1dda7).
`index.html` is Crate Chopper, an earlier web sampler prototype.

## The user's gear
- Pixel 10 (the only target device), with a USB-C hub that charges the phone while devices are connected
- Focusrite Scarlett 2i2: 2 inputs, shared between recording, the FX loop and the mic
- Ableton Push 2: needs its own power supply; controller only, makes no sound
- Ecler WARM2 rotary mixer, no USB; record out, FX send/return (RCA), booth
- 2 × Audio-Technica AT-LP140XP turntables, pitch ±8 / 16 / 24%
- Work Windows laptop (install nothing on it); an iPad is available

## How it's built
- Kotlin app, C++ audio engine on Oboe. No server, works offline.
- Built in the cloud with GitHub Actions; the user installs the APK on the Pixel. Keep the same signing key so updates install over the old version.
- The user tests most evenings, so plan in testing rounds of 15–30 minutes.

## Rules from the user
- Build one part at a time, as STATUS.md says. Don't start the next part without the user saying go.
- Every feature is a first version: keep it simple and expect to change it after real use.
- The user plays in key by ear and knows no theory, so say "works with" or "clashes", not key names.
- Write plainly; the user isn't a developer.
- Test rounds say where everything is: start each part with how to get there from the first screen (button names exactly as in the app), and say where on the screen each button sits ("under the wave", "scroll down to…").

## Must exist from the first build
- **Bug report:** a button on every screen, plus shaking the phone. It makes a zip of the last 30 s of audio (from an in-memory ring buffer), a screenshot, the log, the app version, and the gear state (USB devices, sample rate, buffer size, measured delay), plus an optional note. Saved to Drive or shared. Crash details are saved and offered on next launch. Nothing is sent automatically.
- **Saving:**
  - User files live in a folder the user picks (Storage Access Framework, for example Music/Crate), never only in app-private storage.
  - Non-destructive: originals are never changed.
  - One folder per project: audio plus a versioned JSON project file, with migrations that keep a backup copy first.
  - Atomic autosave (write a temp file, then rename), keeping the last 20 versions.
  - Crash-safe recording (write as it records, repair the header on the next open).
  - The library index (Room) can be rebuilt from the files.
  - Drive backup on Wi-Fi, plus export as zip. Export formats: WAV, FLAC, MP3.

## Facts to remember
- Mixcloud: upload with a personal access token, never an app secret. No more than 3 songs per album and 2 in a row; no song titles in the name or description.
- Spotify's terms ban DJ and sampling apps. Capturing other apps' playback works only where the app allows it.
- Ableton Link is GPL; fine for personal use.
- Discogs: personal access token, entered in the app's settings and stored encrypted. Never commit it.
