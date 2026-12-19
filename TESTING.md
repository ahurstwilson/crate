# Crate test checklist

Every test round in one place, with what a pass looks like. Made 17 Dec 2026 for v0.1.107. The PDF version is `docs/Crate test checklist.pdf` (rebuilt from the same list). Keep this up to date: when a round is done, change its status; when something is built, add its round.

## How to use it

- Install the latest version first (v0.1.107): on the Pixel, open github.com/ahurstwilson/crate/releases/latest → Assets → the .apk → Update.
- Work down a round step by step. Tick Pass, Fail or Skip, and jot a word or two in Notes when something surprises you.
- "What should happen" is what a pass looks like. If it's close but not quite, tick Fail and say what you saw: that's the useful part.
- When something breaks: tap the red Bug button (on every screen) or shake the phone firmly three times, add a note, and save it to Drive.
- To send results back: a photo of the ticked pages is fine, or type "A1 step 4 fail: …" in the chat.
- Rounds are grouped by the gear they need, so you can pick what fits the evening. Section A needs only the phone and headphones.

## All rounds

| Round | What | Needs | Time | Status |
|---|---|---|---|---|
| A19 | Stems trial: split a track into drums, bass, vocals and other (new in v0.1.107) | Phone, headphones, Wi-Fi for the one-time download (174 MB); the charger for step 8; a recording with Now playing lines, and one without | 30 min | Tried 19 Dec on v0.1.113: the split worked and the stems were saved, then it crashed while the phone was charging (fixed in v0.1.118: no crash on v0.1.120, 19 Dec). About 4 min for a 6:47 track, phone a little warm; on v0.1.120, 2:47 for a 4:33 track at 6 cores (0.6×), phone 31.6 → 38.3 °C; the same at 4 cores 2:57. Sound could be better (later) |
| A20 | Sliding between pads in Notes mode (new in v0.1.107) | Phone, headphones; a kit with a synth pad (♪) or a slice with a note in it | 10 min | Not tested yet |
| A18 | Your records as tracks (new in v0.1.98) | Phone, headphones, Wi-Fi (for covers); a recording with Now playing lines, one that starts with a needle drop if you have it (evened out helps); the laptop for step 9 | 30 min | Not tested yet |
| A15 | The new look (new in v0.1.85) | Phone, headphones; a kit and a song you've made before | 20 min | Not tested yet |
| A17 | Publishing a show to Mixcloud (new in v0.1.92) | Phone, headphones, Wi-Fi; a show from A16 made of recordings with Now playing lines; a Mixcloud account | 25 min | Not tested yet |
| A16 | Radio show builder (new in v0.1.85) | Phone, headphones (wired or Bluetooth); two or three recordings in the Recorder (one with a tracklist helps) | 30 min | Not tested yet |
| A14 | Keys, chords and a piano view (new in v0.1.75) | Phone, headphones; a kit with a synth pad (♪); a song with a tune | 25 min | Not tested yet |
| A13 | Effects pedals on Studio tracks (new in v0.1.70) | Phone, headphones; a song with a drum pattern and a tune | 25 min | Not tested yet |
| A12 | Fixes from 16 Dec: Lead, Swing, turning the phone (new in v0.1.70) | Phone, headphones; a song with a tune | 10 min | Not tested yet |
| A10 | Six new synth sounds (new in v0.1.64) | Phone, headphones | 10 min | Tested 16 Dec: all pass except Character on Lead, which felt weak (changed: retest in A12) |
| A11 | Tunes and chords in Studio (new in v0.1.64) | Phone, headphones; a song (a drum pattern helps) | 25 min | Steps 1–14 pass (16 Dec). Step 15: Swing hard to hear (only moves notes on the in-between squares: retest in A12). Steps 16–20 not done yet |
| A1 | Pad patterns (new in v0.1.59) | Phone, headphones, a drum kit | 20 min | Not tested yet |
| A2 | Studio layering (v0.1.57) | Phone, headphones; an edit and a kit; an MP3 | 20 min | Not tested yet |
| A3 | Synth pads: Tone, again (fixed in v0.1.57) | Phone, headphones | 5 min | Tested 15 Dec; Tone on Keys did nothing (fixed) |
| A4 | Editor: more kinds of song, and the grid | Phone, headphones; 4 different tracks | 25 min | Partly tested 15 Dec: needs more songs; grid buttons not tried |
| A5 | Sampler: what's left from rounds 1 and 2 | Phone, headphones | 25 min | Partly tested 15 Dec: hits and BPM need more songs; Notes, Chords, file kits, export not tried |
| A6 | Sample packs | Phone, headphones; a free sample pack zip in Downloads | 20 min | Not tested yet |
| A7 | Records, without the decks | Phone; laptop or iPad playing music | 25 min | Import works (with the phone locked). Most of the rest not confirmed |
| A8 | Recorder: levels (round 2) | Phone mic; laptop playing music | 20 min | Not tested yet |
| A9 | Bug reports, saving and files | Phone | 10 min | Steps 1–4 pass (16 Dec), shake included |
| B1 | 2i2: sound out and in | Phone, hub, 2i2, headphones on the 2i2; laptop + jack cable | 20 min | Recorder with the 2i2 all passed (15 Dec). The rest not tested |
| C1 | Gear: round trip and the FX loop | Phone, hub, 2i2, WARM2, 2 × RCA to 6.35 mm cables | 25 min | Not tested yet |
| C2 | Records at the decks | Decks, WARM2, 2i2, phone | 30 min | Waiting for the decks |
| C3 | Recording a real set, and set review | Decks, WARM2, 2i2, phone | 45 min | Started 19 Dec: the graphs show (the user wants to understand them better before marking). A two-record recording, tapping only the first: the second record (a different tempo) wasn't spotted. Levels didn't need evening out (retest later) |
| D1 | Push 2: gear test | Push 2 with its power supply, hub, phone | 15 min | Tested 19 Dec: pads, lights, soft and hard hits, buttons all work (timing number not noted). Pads stopped when the phone locked (fixed in v0.1.109: the screen stays on with Push 2) |
| D2 | Push 2: Sampler | Push 2, phone, headphones | 20 min | Tested 19 Dec on v0.1.111: all work. Knob order didn't match the screen, and locking the phone by hand left some pads lit (both changed in v0.1.113) |
| D3 | Push 2 with the phone locked (new in v0.1.118) | Push 2, phone, headphones (or the 2i2) | 10 min | Not tested yet |

## A. Phone and headphones

Nothing else needed. Do these first.

### A19. Stems trial: split a track into drums, bass, vocals and other (new in v0.1.107)

**Needs:** Phone, headphones, Wi-Fi for the one-time download (174 MB); the charger for step 8; a recording with Now playing lines, and one without · **Time:** about 30 min · **Status:** Tried 19 Dec on v0.1.113: the split worked and the stems were saved, then it crashed while the phone was charging (fixed in v0.1.118: no crash on v0.1.120, 19 Dec). About 4 min for a 6:47 track, phone a little warm; on v0.1.120, 2:47 for a 4:33 track at 6 cores (0.6×), phone 31.6 → 38.3 °C; the same at 4 cores 2:57. Sound could be better (later)

**Getting there:** First screen → Open Crate (your recordings) → tap a recording → scroll down to "Share and export": the new Split into stems… is the second button there, under Save as tracks…. The Split into stems screen, top to bottom: the recording's name; The stems model (Ready ✓, or Download the stems model); Pick a track (one button per track, ● on the picked one) or, with no tracklist, Pick a stretch; Split (2 cores / 4 cores / 6 cores, the big blue Split into stems button, then the progress); Listen (Drums / Bass / Vocals / Other, then All four / Original, ▶ Play, ◀ 10 s, 10 s ▶, the bar and the files).

| # | What to do | What should happen |
|---|---|---|
| 1 | Open a recording with a tracklist and tap Split into stems…. | The Split into stems screen opens. Under The stems model: "Not downloaded yet: about 174 MB, once…" and a Download the stems model (174 MB) button. Under Pick a track, one button per track ("● 1. Artist – Title · 5:12" for the picked one, ○ for the rest). The big button is greyed out until the model is there. |
| 2 | On Wi-Fi, tap Download the stems model (174 MB). Keep the screen open. | "Downloading… 1% of 174 MB" counts up (a minute or a few, depending on the Wi-Fi), then "Ready ✓ (Models/htdemucs.onnx in your Crate folder, 174 MB)". In the Files app, Music/Crate/Models/ has htdemucs.onnx and model.json, and no .part file. |
| 3 | Pick a track of about 5 minutes with drums, bass and a voice (●). Leave 4 cores picked. Note the time on the clock, and how warm the phone feels. | The picked track has the ●. 4 cores is filled. |
| 4 | Tap Split into stems. Don't leave the screen; let the screen stay on. | "Opening the model…", then "Splitting: piece 2 of 52… About 4 min 10 s left" and under it the time so far and the phone's temperature ("phone 33.0 °C, cool, battery 80%"). The time left settles after a few pieces. The screen doesn't go dark. Write down roughly how long it says. |
| 5 | Wait for it to finish (a 5-minute track might take 3–8 minutes: that's what we're finding out). | "Saving drums…" and the rest, then "Done in 4 min 31 s for 5:12 of music (0.9× the track's length)" and the phone's temperature before, after and at its warmest. Note the time it took, the temperatures, and how warm the phone feels. |
| 6 | Under Listen, tap Drums (it starts playing), then Bass, Vocals, Other, using ◀ 10 s / 10 s ▶ or the bar to try the busiest part. | Each one plays on its own and switching keeps the place. Drums: just the drums (some cymbal or hi-hat may be thin). Bass: the bassline. Vocals: the voice, perhaps with a little of the rest leaking in. Other: everything else (keys, guitar, pads, strings). Note how clean each one sounds, as a mark out of 5. |
| 7 | Tap All four, then Original, a few times in the same place. | All four together sound like the original: if anything's missing or sounds watery, note what (that's what the split lost). Vinyl crackle and hiss usually end up in Other. |
| 8 | Plug the phone in. Pick another track, tap 6 cores, and split it. Then the same with 2 cores on a short track if you have time. | With 6 cores: quicker, the phone warmer (note both). With 2: slower and cooler. Each one's time is noted. |
| 9 | While a split is running, tap ■ Stop. | "Stopping…", then "Stopped after … Nothing was saved for this track." No half-made files in the folder. The phone goes back to normal. |
| 10 | In the Files app, open Music/Crate/Exports/<recording name>/stems/. | One folder per track split ("Artist – Title"), each with drums.wav, bass.wav, other.wav and vocals.wav (about 17 MB a minute each). No .part files. |
| 11 | Open a recording without a tracklist (or a test recording) → Split into stems…. | Pick a stretch instead of Pick a track: "From 0:00 to 1:00", ◀ 1 min / ◀ 10 s / 10 s ▶ / 1 min ▶, and 30 s / 1 min / 3 min / 5 min. Move it to some music, pick 1 min and split: the files go in stems/Stretch 0-30 to 1-30/ (or the times you picked). |
| 12 | Go back to a track you split earlier. | Under Listen, it can be played straight away, without splitting again. |
| 13 | Play the recording on its own screen. | It's unchanged. |
| 14 | Tap the red Bug button, add the note "stems timings", and save it to Drive. | The bug report zip has trials.txt in it, with a line per split: the track, how long it took, the cores, and the phone's temperature and battery before and after. (This is how the timings get back to Claude.) |

### A20. Sliding between pads in Notes mode (new in v0.1.107)

**Needs:** Phone, headphones; a kit with a synth pad (♪) or a slice with a note in it · **Time:** about 10 min · **Status:** Not tested yet

**Getting there:** First screen → Open Sampler → under "Your kits", tap a kit → pick a synth pad (♪) → scroll up to Pads (above the 16 pads) and tap Notes. The 16 pads are then notes, lowest at the bottom left.

| # | What to do | What should happen |
|---|---|---|
| 1 | In Notes mode, put a finger on the bottom left pad and slide it slowly to the right, along the bottom row, without lifting. | Each pad plays its note as the finger reaches it, and the one before stops. The pad under your finger glows amber; the others don't. |
| 2 | Slide up and down a column, then quickly across the whole grid, and lift. | You can run up and down the notes. The last note stops when you lift. No notes are left hanging. |
| 3 | Rest a finger on the line between two pads and wiggle it a little. | It stays on one note: it doesn't flicker between the two. It only moves on once the finger is clearly on the next pad. |
| 4 | Slide a finger off the edge of the pads, then back on. | Off the pads the note stops; coming back on plays the pad you land on. |
| 5 | Two fingers: hold one still on a pad and slide the other along a row. Then slide both at once in different directions. | Each finger works on its own: the held note keeps playing while the other runs along; sliding both, each plays its own notes, and each pad under a finger glows. |
| 6 | Slide one finger onto the pad the other finger is holding, then away again. | The held note keeps playing the whole time (it isn't cut off or played twice). |
| 7 | Tap Chords, then slide along a row. | Each pad's chord plays as you reach it and the one before stops. |
| 8 | Tap Pads (back to Pads mode) and slide a finger across the pads. | As before: only the pad you first touched plays. Sliding across doesn't set off the others. |

### A18. Your records as tracks (new in v0.1.98)

**Needs:** Phone, headphones, Wi-Fi (for covers); a recording with Now playing lines, one that starts with a needle drop if you have it (evened out helps); the laptop for step 9 · **Time:** about 30 min · **Status:** Not tested yet

**Getting there:** First screen → Open Crate (your recordings) → tap a recording that says "· … tracks" → scroll down to "Share and export": the new Save as tracks… is its first button. (Straight after recording: Recorder → Open it.) The Save as tracks screen, top to bottom: the recording's name; Tracks (Tick all / Untick all, then a box for each track with its times, ◀ 1 s / ◀ 0.1 / 0.1 ▶ / 1 s ▶ and ▶ Before / ▶ After); Save (AIFF / FLAC / MP3 320k, Use the evened-out levels, Trim quiet…, the big blue Save button); Saved (the files and Share all).

| # | What to do | What should happen |
|---|---|---|
| 1 | Tap Save as tracks…. | The Save as tracks screen opens. Under Tracks, one box per Now playing line (markers don't count), all ticked: "1. Artist – Title", then "0:00 → 4:12 · 4:12 long" and the record's name and year. The first says "Starts at 0:00.0 (the beginning)"; the others "Cut at … · at your tap". |
| 2 | On track 2, tap ▶ Before, then ▶ After. | Before plays the 4 seconds up to the cut and stops by itself; After plays the 4 seconds from the cut. Together they tell you if the cut is in the right place. |
| 3 | Move track 2's cut: tap 1 s ▶ or ◀ 1 s, then 0.1 ▶ / ◀ 0.1 to fine-tune, until After starts where you want the record to start. | Each tap moves the cut, plays the new start, and the line says "… s after your tap" (or before). Track 1's end time moves with it. It won't move past the track before or after ("It can't move further that way"). |
| 4 | Press Back to the recording, then tap Save as tracks… again. | Your moved cut is still there. (The tracklist's own times on the recording's screen haven't changed.) |
| 5 | Tap Untick all, then tick two tracks (the first track of the set, and one from the middle of the mix). | The big button says "Save 2 tracks as AIFF". |
| 6 | Look at Save. | AIFF is filled. "Use the evened-out levels" is ticked if you've run Even out levels on this recording, or greyed out with a line saying you can run it first. "Trim quiet and the needle drop…" is ticked. |
| 7 | On Wi-Fi, tap Save 2 tracks as AIFF. Keep the screen open. | "Finding covers…", then "Saving 1 of 2: Artist – Title… %", then "Saved 2 files to Exports/<recording>/". Under Saved, each file's name with its BPM (if you tapped one), year, "cover ✓" (or "no cover"), any trimming, and its size (about 10 MB a minute). |
| 8 | In the phone's Files app, open Music/Crate/Exports/<recording name>. | Two files named "Artist – Title.aiff". No .part files left behind. |
| 9 | Back in Crate, tap Share all (to Drive…) → Drive → pick a folder. On the laptop, download one and open it in VLC (or Rekordbox, iTunes, or Windows' file Properties → Details). | It plays. Artist, title, album (the record), year, BPM and the cover show. |
| 10 | Listen to the start and end of the first track of the set, then the start and end of the one from the mix. | The first starts at the music: no needle thump and no long quiet before it. Neither file clicks at either end; the mixed one starts and ends mid-blend, where you set the cut. |
| 11 | Pick FLAC and save the same two again; then MP3 320k. | Files with the same names, ending .flac and .mp3, appear next to the AIFFs. FLAC is smaller than the AIFF (note how much); MP3 much smaller (about 2.4 MB a minute). MP3 and FLAC take longer to make than AIFF. Saving again replaces files with the same name. |
| 12 | If the recording is evened out: untick Use the evened-out levels, save one track as AIFF, and compare it with the evened-out one. | Unticked: the track as it was recorded (may be quieter or louder than the others). Ticked: about as loud as the rest of the set. ▶ Before / ▶ After play whichever you've picked. |
| 13 | Tick all and tap Save. Part way through, tap ■ Stop. | It stops soon after. Files already finished are kept; the one being made is left out (no half-made file). |
| 14 | Go back and play the recording on its screen. | It's unchanged, and so are its tracklist times. |
| 15 | If a CDJ or Rekordbox is to hand: copy the AIFFs to a USB stick and browse it on the player (or import them into Rekordbox). | Titles and artists show; the cover shows where the player shows artwork. (A proper Rekordbox USB comes later.) |

### A15. The new look (new in v0.1.85)

**Needs:** Phone, headphones; a kit and a song you've made before · **Time:** about 20 min · **Status:** Not tested yet

**Getting there:** Every screen has the new look: open each from the first screen (Open Records, Open Recorder, Open Sampler, Open Editor, Open Studio, Gear tests (2i2, delay, pads, other apps)). Knobs, steps 5–11: first screen → Open Sampler → under "Your kits", tap a kit → tap a pad; its settings are below the 16 pads. Studio knobs, steps 12–14: first screen → Open Studio → tap a song under "Your songs".

| # | What to do | What should happen |
|---|---|---|
| 1 | Look at the first screen. | Dark screen; things grouped on cards under Gear, Your folder and Tools. The red Bug button is now in the top right corner. Same buttons, in the same order as before. |
| 2 | Open each tool in turn (Records, Recorder, Sampler, Editor, Studio, Gear tests) and look around. | The same dark cards everywhere, with the same buttons and names as before. Help lines are all one size, in grey. Round-cornered buttons. Nothing has moved to a different place on the screen. |
| 3 | In the Recorder, look at the source choice at the top. | One row of joined buttons; the picked one is filled with a blue edge (no ✓ any more). |
| 4 | Tap the red Bug button (top right) on any screen. | The bug report opens as before. Cancel it. |
| 5 | Sampler: look at the 16 pads, then play some. | Blue pads are the home note and glow softly; a held pad glows amber. Pads / Notes and the other choices are rows of joined buttons, the picked one filled. |
| 6 | Look at the pad's settings under the pads. | The sliders are now round knobs with an amber arc, three to a row: Pitch, Volume, Pan, Filter, Attack (fade in), Release (fade out), and on a synth pad Tone and Character. Each has its name under it and its value. |
| 7 | Put a finger on Volume and drag up, then down. | It turns: up (or right) turns it up, down turns it down. The value shows bigger, in amber, while you turn. The page doesn't scroll while you turn a knob. |
| 8 | Turn Pan, then double tap it. | Double tap puts it back to the middle. Turning slowly past the middle, it sticks there for a moment (with a small buzz), so it's easy to find. |
| 9 | Double tap Volume, Attack and Character. | Each goes back to its starting value: Volume 100%, Attack none, Character where a new synth pad starts. |
| 10 | Play a pad while you turn Filter. | You hear it change as you turn, as with the old slider. |
| 11 | Leave the kit and open it again. | The knobs are where you left them. Older kits sound exactly as before. |
| 12 | Studio: tap a clip, then a track. | Clip volume, Track volume and Pan are knobs now. Double tap Pan: middle again. |
| 13 | Tap a pattern or a tune. | Swing and Row volume (pattern) or Tone and Character (tune) are knobs. |
| 14 | Scroll down to Pedals and add one (or look at one you have). | Each pedal's settings are knobs on its own panel; On / Off shows filled when on. Its knobs are heard while it plays. |
| 15 | Play an older song all the way through. | It sounds exactly as before. |

### A17. Publishing a show to Mixcloud (new in v0.1.92)

**Needs:** Phone, headphones, Wi-Fi; a show from A16 made of recordings with Now playing lines; a Mixcloud account · **Time:** about 25 min · **Status:** Not tested yet

**Getting there:** First screen → Open Studio → tap your show under "Your songs" → scroll down the Show card, past Use the next take, to the new Publish to Mixcloud… button. The Publish screen, top to bottom: Mixcloud page (name, description, tags, picture), Tracklist, MP3, Upload. Getting a token (step 7) is on mixcloud.com in a browser.

| # | What to do | What should happen |
|---|---|---|
| 1 | Tap Publish to Mixcloud…. | The Publish screen opens with the show's name filled in. |
| 2 | Look at Tracklist. | One line per track the show plays: the time into the show, then "Artist – Title", in order. Times line up with where each track starts in the show (a crossfade counts from its start). Under it, a green ✓ if it fits Mixcloud's rules, or amber lines saying what doesn't. |
| 3 | Put a song title from the tracklist into the Description. | An amber line straight away: "The description has a song title in it…". Take it out again: back to green (if nothing else is wrong). |
| 4 | Type a few tags with commas (e.g. funk, soul, disco). Tap Pick a picture… and pick a photo. | "Picture:" shows the photo's name. Leave the screen (Back) and open it again: name, description, tags and picture are all still there. |
| 5 | Under MP3, tap Make the MP3. Keep the screen open. | "Making the MP3… %" counts up (the screen stays on); an hour's show may take several minutes. Then "Made Exports/<show>.mp3: turned up … dB to streaming loudness." Tap ■ Stop part-way on a second try: it stops and the earlier MP3 is still there. |
| 6 | Tap Share the MP3 → Drive. Play it on the laptop. | It plays start to end, sounds like the show in the app (crossfades, your voice, the music dipping), about as loud as other things on Mixcloud or Spotify, with no crackles. |
| 7 | On mixcloud.com/developers (logged in, in a browser): Personal access tokens → Create a token → Read and write; pick how long it lasts. Copy it. In Crate: Mixcloud token… → paste → Save. | The line says "Mixcloud token: saved". (The token never shows again in Crate; Remove is in the same box.) |
| 8 | On Wi-Fi, tap Upload to Mixcloud (private). If it asks "Upload anyway?", read why and tap Upload. | It checks the token ("Token works (your name)"), makes a fresh MP3, then "Uploading… %", then "Sent: Mixcloud is checking it…", then "Uploaded, private: https://www.mixcloud.com/…". |
| 9 | Tap Open it on Mixcloud. | The show's page on Mixcloud: private (only you, or people with the link), with your name, description, tags, picture and the tracklist at the right times. It plays. |
| 10 | On Mixcloud, make it public (or delete it if it was only a test). | Done on Mixcloud's site; Crate doesn't change it after the upload. |
| 11 | Try Upload with a wrong token (Mixcloud token… → paste "abc" → Save), then put the real one back. | Within a few seconds (before any MP3 is made) it says Mixcloud didn't accept the token, and nothing is uploaded. |

### A16. Radio show builder (new in v0.1.85)

**Needs:** Phone, headphones (wired or Bluetooth); two or three recordings in the Recorder (one with a tracklist helps) · **Time:** about 30 min · **Status:** Not tested yet

**Getting there:** First screen → Open Studio → New show (next to New song, at the top) → Make it. The show opens on the song screen: the timeline (Music and Voice lanes), ▶ Play under it, then the new "Show" card just under Undo / Redo / Snap: + Add recordings, the three knobs, the big red ● Record a link, then Measure the delay and the takes. Export WAV is at the bottom under "Song".

| # | What to do | What should happen |
|---|---|---|
| 1 | Tap + Add recordings. | A list of your recordings, newest first. Each has "the whole recording" with its length, and under it (indented) each track from its tracklist with where it starts and how long it is. |
| 2 | Tick two or three (whole ones, or tracks out of a tracklist), then Add. | They go on the Music lane one after another, in the order you ticked them. The ruler shows minutes:seconds. Where two overlap there's a darker wedge: the crossfade. |
| 3 | Put the cursor a little before the first join (tap the Music lane there), then ▶ Play. | One blends into the next over about 8 seconds, with no dip or jump in loudness. Nothing is copied: it plays straight from the recordings. |
| 4 | Turn Crossfade to 3 s, then tap ▶ Play again before the join. | The recordings move closer together (shorter wedges) and blend over 3 seconds. Double tap the knob: back to 8 s. |
| 5 | Tap Measure the delay, with headphones on. Say "ta" clearly along with each of the 8 clicks. | After the last click it says "Recording delay: … ms (measured)" and how many it heard. If it heard too few it asks you to try again. You only need to do this once. |
| 6 | Put the cursor near the end of the first recording. Tap ● Record a link and talk for 15 seconds over the music, then tap ■ Stop. | While recording, the button says ■ Stop, the music plays in your headphones and a mic level shows under the button. After Stop it says "Kept: … on the Voice track" and a Link block appears on the Voice lane. |
| 7 | Put the cursor a few seconds before the link and tap ▶ Play. | Your voice is in time with what you heard as you spoke. The music goes down a little before you start talking, stays under your voice, then comes back up about a second and a half after you stop. |
| 8 | Turn Music dips to 6 dB and Back up to 3 s while it plays. | The music dips less, and comes back more slowly. Double tap each: back to 12 dB and 1.5 s. |
| 9 | Record the same link again (cursor at the same spot). | A new Link block; the old one is greyed out on the Voice lane and isn't played. Nothing is deleted. |
| 10 | Tap the new link, then Use the next take (under the takes line). Play it. | The line says which take is playing ("playing take 1"); the old take plays and the new one is greyed out. Tap again to swap back. |
| 11 | Record a link while the music is past the last recording's end (cursor after it). | It still records (silence in the headphones), and the link sits after the music. |
| 12 | Tap Export WAV (scroll down to "Song"). | It saves Exports/<show name>.wav and offers to share it. Play it: crossfades, voice and dips as in the app; the greyed-out takes aren't in it. |
| 13 | Leave the show and open it again from "Your songs" (it says "Show" instead of a tempo). | Everything is as you left it: recordings, links, takes, knob settings. There's no Tempo card for a show. |
| 14 | Open the Recorder and play one of the recordings you used. | It's unchanged. |

### A14. Keys, chords and a piano view (new in v0.1.75)

**Needs:** Phone, headphones; a kit with a synth pad (♪); a song with a tune · **Time:** about 25 min · **Status:** Not tested yet

**Getting there:** Sampler, steps 1–7: first screen → Open Sampler → under "Your kits", tap a kit → pick a synth pad (♪) → scroll up to Pads (above the 16 pads) and tap Notes. The piano keyboard is the first thing under Pads / Notes, above − Octave / + Octave / Chords. Studio, steps 8–15: first screen → Open Studio → tap a song under "Your songs" → tap a tune on the timeline; the piano is at the top of the "Tune" part, above the grid.

| # | What to do | What should happen |
|---|---|---|
| 1 | Look at the piano under Pads / Notes. | Two octaves of black and white keys with their names (C, D, E…, sharps on the black keys). One key in each octave is blue and says "home" (C for a synth pad with Pitch as it is). Seven keys an octave are light; the others are grey (white keys) or black. |
| 2 | Play the 16 pads. Then hold two pads at once. | Each pad lights its key amber while held; the blue pads light the home key. Only light keys light up: every pad works with the others. |
| 3 | Tap a different key on the piano, say the G. | You hear the new home note. G is now blue "home", the light keys move with it, and the line under the pads says "Home note picked on the piano". Play the pads: the same tune shape, just higher or lower. |
| 4 | Tap Chords several times, playing a pad after each tap. | The button goes Chords: 3 notes → 4 notes → Open → 2 notes → off. 3 notes is as before; 4 notes is fuller; Open is spread wide (the amber keys reach into the top octave); 2 notes is thinner. All of them work together, and every amber key is a light one. |
| 5 | Move this pad's Pitch slider (in its settings, below the pads) up by 2, then back to as it is. | The blue home key moves up two keys (with the light keys), then back. |
| 6 | Leave the kit (Back) and open it again; tap Notes. | The home note you picked is still there. (Chords starts off again.) |
| 7 | Pick a slice pad with a played or sung note (not a drum), tap Notes and wait for it to listen. Tap a piano key. Then try Match a record… and pick a record. | The piano shows the slice's home note; tapping a key moves the pads to it. Picking a record replaces your pick (the line says "Following …"). If the slice's note can't be heard, the piano shows no home note and tapping a key says why. |
| 8 | Studio: with the tune picked, look at the piano at the top of Tune. | The home key is blue (C if Pitch is "as it is"; it follows Pitch − / +), the note set's keys are light. |
| 9 | Tap a row's left end ("home" and others) on the grid, then draw a note. | You hear it, and its key flashes amber on the piano for a moment. |
| 10 | Tap ▶ Loop pattern and watch the piano. | The keys of whatever plays at the red line light amber, in time. |
| 11 | While it loops, tap another piano key, say the A. | The whole tune moves to the new home note straight away; the notes stay in the same places on the grid. The line under Sound says the new pitch. Undo puts it back. |
| 12 | Tap Chords (next to ▲ Higher / ▼ Lower) to Chords: 4 notes and draw a note; then Open and draw another; then 2 notes and another; then off. | Each note keeps the chord it was drawn with (the fainter rows show its other notes; Open reaches a long way up). They all work together. Chords: off draws single notes again. |
| 13 | Tap Note set: bright / dark. | The light keys change to the darker set; the home key stays. The notes stay where they are on the grid. |
| 14 | Press Back to the Studio screen, open the song again, tap the tune. | The home note, and each note's chord, are as you left them. |
| 15 | Open a song made before this version that has a tune with chords. | It sounds exactly as before (its chords are 3 notes). |
| 16 | Push 2 (if it's to hand): in Notes mode press Scale a few times. | Scale switches chords on and off; it plays the shape last picked on the phone. The piano lights the notes you hold on the Push. |

### A13. Effects pedals on Studio tracks (new in v0.1.70)

**Needs:** Phone, headphones; a song with a drum pattern and a tune · **Time:** about 25 min · **Status:** Not tested yet

**Getting there:** First screen → Open Studio → tap a song under "Your songs". On the song screen, top to bottom: the timeline, ▶ Play / Start / Zoom, Undo / Redo / Snap, Picked clip, Pattern or Tune (while one is picked), Picked track, then the new "Pedals" part (just under + Add a track / Delete this track), then Tempo.

| # | What to do | What should happen |
|---|---|---|
| 1 | Tap the drum pattern's lane on the timeline to pick its track. Scroll down to Pedals and tap + Add a pedal → Echo. | A card "1 · Echo" with ✓ On, ▲, ▼ and ✕, and three sliders: Time ¾ beat, Repeats 40%, Mix 35%. The line above says "On <track>: Echo". |
| 2 | Scroll up and tap ▶ Play (or pick the pattern and ▶ Loop pattern). Scroll back down to the Echo card. | The drums have echoes, in time with the beat. |
| 3 | While it plays: move Time through its steps (¼ beat to 2 beats), then Repeats, then Mix. | Every Time step stays in time with the beat; Repeats gives fewer or more repeats; Mix makes them quieter or louder. Each change is heard within about a quarter of a second. |
| 4 | Tap ✓ On (it changes to Off), then tap it again. | Off: the echo goes, with no click; On: it comes back. |
| 5 | + Add a pedal → Reverb. While it plays, move Size from left to right, then Tone and Mix. | Size goes from a small room to a huge hall; Tone darker or brighter; Mix more or less of it. |
| 6 | Pick the tune's track. + Add a pedal → Drive. Move Drive all the way right, then Level. | Gritty and distorted, but no louder than without it. Level at the middle says "same as without"; left is quieter, right a little louder. |
| 7 | + Add a pedal → Filter. Move Filter left, then right. Turn Resonance up. Then move Wobble up. | Left is darker, right thinner, the middle is off. Resonance adds a whistle at the edge. Wobble sweeps the sound once every beat, in time. |
| 8 | + Add a pedal → Lo-fi. Move Crunch and Grain. | A crunchy, old-sampler sound; at none it's clean again. |
| 9 | On the tune's track, tap ▼ on Drive so it goes under the Filter. | The cards swap; the line above shows the new order ("Filter → Drive"). The sound changes a little: the order matters. |
| 10 | Tap ✕ on a pedal, then Undo (near the top). | The pedal goes; Undo brings it back with its knobs as they were. |
| 11 | Tap ■ Stop. Put the cursor near the end of the song and ▶ Play. | After the last clip ends, the song plays on until the echoes and reverb have died away, then stops. |
| 12 | Press Back to the Studio screen, open the song again. | Each track has its own pedals, in the same order, on or off, with the same knobs. |
| 13 | Song → Export WAV → share to Drive → play it on the laptop. | The pedals are in the WAV, with the echoes and reverb dying away at the end, and no clicks or crackles. |
| 14 | Put two or three pedals on each of four tracks and play the song. | It plays smoothly, with no stutters or gaps. |

### A12. Fixes from 16 Dec: Lead, Swing, turning the phone (new in v0.1.70)

**Needs:** Phone, headphones; a song with a tune · **Time:** about 10 min · **Status:** Not tested yet

**Getting there:** First screen → Open Sampler → under "Your kits", tap the kit with your Lead pad (for step 1); then first screen → Open Studio → tap a song under "Your songs" (steps 2–4).

| # | What to do | What should happen |
|---|---|---|
| 1 | Pick your Lead pad (♪). Hold it while you move Character slowly from left to right, then back. | The sound changes all along the slider, not just at the far right: thinner, more nasal and brighter, without getting quieter. Tone still makes it darker or brighter. |
| 2 | In Studio, tap a tune on the timeline. Put a few short notes (New notes: 1 square long) on squares 2, 4, 6 and 8, and some on 1, 3, 5, 7. Tap ▶ Loop pattern, then move Swing (under the grid) to 50% and back to none. | The notes on 2, 4, 6, 8 come later at 50%, for a clear shuffle; the ones on 1, 3, 5, 7 stay put. The line under Swing says which squares it moves. |
| 3 | Same with a drum pattern: hats on every square, then Swing to 50%. | The hats shuffle; kicks and snares on 1, 5, 9, 13 stay put. |
| 4 | With a pattern or tune picked and some changes made, turn the phone sideways, then back upright. Try it while it loops, too. Then make a change and press Back straight away, and open the song again. | Nothing is lost when the phone turns: the notes, the picked clip and Undo all stay. Opening the song straight after leaving shows your last change. (The Editor's edit screen also keeps everything when turned.) |

### A10. Six new synth sounds (new in v0.1.64)

**Needs:** Phone, headphones · **Time:** about 10 min · **Status:** Tested 16 Dec: all pass except Character on Lead, which felt weak (changed: retest in A12)

**Getting there:** First screen → Open Sampler → under "Your kits", tap a kit → tap bank B (above the pads) → tap an empty (dark) pad → scroll down a little to "Sound". The sound buttons are now in three rows: Slice Bass Keys Pad / Pluck 808 Organ Brass / Strings Lead Bell.

| # | What to do | What should happen |
|---|---|---|
| 1 | Tap 808. Scroll up and hold the pad for a few seconds. | A deep boom that starts a little higher and drops, then fades away by itself over a couple of seconds, even while you hold. The pad shows ♪. |
| 2 | Still on 808: move Character all the way right and tap the pad; then Tone all the way left, then right. | Character makes it gritty and distorted. With grit, Tone left is a muffled rumble, right is a bright buzz. |
| 3 | Another empty pad → Organ. Hold it, let go. Then Character right, and Tone both ways. | A steady organ note for as long as you hold, stopping when you let go. Character makes it fuller and buzzier; Tone darker or brighter. |
| 4 | Another empty pad → Brass. Tap it a few times, then hold it. | A horn-like note whose brightness swells in quickly at the start of each note. Character makes it rougher. |
| 5 | Another empty pad → Strings. Hold it for two seconds. | It fades in softly (about a quarter of a second) and, after a moment, has a gentle wobble, like a string section. Character makes it wider and the wobble a little deeper. |
| 6 | Another empty pad → Lead. Hold it; then move Character. | A buzzy note for tunes, with a slight wobble once held. Character right makes it thinner and more nasal. |
| 7 | Another empty pad → Bell. Tap it. | A bright, glassy note that rings and fades away by itself. Character right makes it more clangy; Tone brighter or softer. |
| 8 | Pick the Bell or Strings pad, scroll up to Pads → Notes, then play a tune. Tap Chords and play again. Tap Pads to go back. | In tune all the way up and down; the chords sound good together, as with the first four sounds. |
| 9 | Tap Bass, Keys, Pad and Pluck on a pad. | Exactly as before (they haven't changed). |
| 10 | Press Back to the Sampler screen, open the kit again. | The new ♪ pads are still there with their sounds, Tone and Character. |

### A11. Tunes and chords in Studio (new in v0.1.64)

**Needs:** Phone, headphones; a song (a drum pattern helps) · **Time:** about 25 min · **Status:** Steps 1–14 pass (16 Dec). Step 15: Swing hard to hear (only moves notes on the in-between squares: retest in A12). Steps 16–20 not done yet

**Getting there:** First screen → Open Studio → tap a song under "Your songs" (or New song → name it → Make it). On the song screen, top to bottom: the timeline, ▶ Play / Start / Zoom, Undo / Redo / Snap, Picked clip, then "Tune" (only while a tune is picked), then Picked track with the add buttons.

| # | What to do | What should happen |
|---|---|---|
| 1 | Tap an empty spot at the far left of a track's lane (bar 1); use + Add a track (bottom of Picked track) if the lanes are full. Scroll down to Picked track → A tune (next to A pattern). | A list: your kits' synth pads first ("Kit name, pad B1 · Bass"), then the ten sounds, "Bass, as it starts" to "Bell, as it starts". |
| 2 | Pick "Keys, as it starts". | A one-bar block called "Keys tune" at bar 1, and a "Tune" section under Picked clip with a grid: 15 rows of 16 squares. Three rows are blue and say "home" on the left (bottom, middle, top). |
| 3 | Tap "home" at the bottom left, then the left end of each row going up. | Each plays one note, going up step by step. Any two of them work together; the blue rows are the same note an octave apart. |
| 4 | Tap the first square of the bottom (home) row. | A note 2 squares long appears, with a white mark where it starts, and you hear it. Tap the note again: it goes. Undo brings it back. |
| 5 | Put in a short tune: a few notes on different rows across the bar. Tap ▶ Loop pattern (under the grid). | It plays round and round in time, with a red column moving along. The notes are in tune with each other. Small marks show on the tune's block in the timeline. |
| 6 | While it loops: put a finger on an empty square and drag right about 6 squares, then let go. | While you drag, a faint note stretches with your finger; you get one long note, held for as long as it's drawn. Heard the next time round. |
| 7 | Tap "New notes: 2 squares long" (under ▲ Higher / ▼ Lower) a few times, tapping a square after each. | It goes 4, 8, 16, 1, 2 squares, and each tap makes a note that long. A note never runs past the end of the tune. |
| 8 | Tap Chords (it shows ✓). Tap squares 1, 5, 9 and 13 on four different rows near the bottom. | Each tap makes a solid note with two fainter ones above it (three notes played together), and you hear a chord. The four chords work one after another. To take a chord away, tap its solid note. |
| 9 | Tap "Note set: bright". | It says dark: the tune and chords sound sadder, but the notes stay where they are on the grid. Tap again for bright. |
| 10 | Tap ■ Stop loop. Under Sound (below Swing): tap Pitch + twice, then Pitch − twice. | Each tap plays the home note a step higher or lower, and the line says "pitch +1", "+2"…; the whole tune moves with it. (For fitting a record by ear.) |
| 11 | Tap Sound… → Strings (you hear a note). Tap ▶ Loop pattern, then while it loops try Sound… → Bass, Bell and 808. | Each time, the same notes carry on playing on the new sound. Bass sounds an octave lower than Keys; 808 lower still. |
| 12 | While it loops, move Tone and Character. | The sound changes from the next note on. |
| 13 | Tap ▲ Higher, then ▼ Lower twice. | The grid shows higher, then lower notes (still three blue home rows). Notes you can't see still play. |
| 14 | Tap ■ Stop loop. Tap Length: 1 bar → 2 bars. Tap Bar 2 and change a note or two. Loop it. | Bar 2 starts as a copy of bar 1; looping plays both. Clear bar takes away the notes in the bar shown, and Undo brings them back. |
| 15 | While it loops, move Swing to 50%. | Notes that start on the 2nd, 4th, 6th… square come later, for a shuffle (notes on 1, 3, 5… stay put, so put some on the in-between squares first). Back to none. |
| 16 | Put the tune on its own track under a drum pattern (A1). Picked clip → Repeats + a few times. Scroll up, ▶ Play. Then Tempo → +1 five times and play again. | Tune and drums play together in time. At the new tempo the tune is faster but at the same pitch. |
| 17 | Pick the tune → Copy. Change the copy's notes and its sound. | The first tune keeps its notes and sound. |
| 18 | In the Sampler, make or pick a synth pad (♪) and change its Tone or pitch. Back in Studio: A tune → that pad ("Kit, pad B1 · …"). | The tune sounds like the pad as it is in the kit. If the kit's Notes follow a record (Match a record…), the tune does too. |
| 19 | Press Back to the Studio screen, open the song again. | Everything is as you left it: notes, chords, sound, pitch, note set, length, swing. |
| 20 | Song → Export WAV → share to Drive → play it on the laptop. | The tune is in the WAV, in time, with no clicks or crackles. |

### A1. Pad patterns (new in v0.1.59)

**Needs:** Phone, headphones, a drum kit · **Time:** about 20 min · **Status:** Not tested yet

**Getting there:** First screen → Open Studio → tap a song under "Your songs" (or New song → name it → Make it). No drum kit yet? Open Sampler → Sample packs and sounds → Add Crate's own drums → Make a drum kit from this pack.

| # | What to do | What should happen |
|---|---|---|
| 1 | Tap an empty spot at the far left of a track's lane (bar 1). Scroll down to Picked track → A pattern (under An edit / A kit pad / A sound file) → your drum kit → leave the ticks → OK. | A message "Copying 8 pads…", then a new block at bar 1 one bar long, and a "Pattern" section appears under "Picked clip" with a grid: 8 rows (A1–A8), 16 squares each. |
| 2 | Tap each pad's name on the left of the grid (A1, A2…). | Each plays its sound once, straight away: kick, snare, hats, as in the kit. The tapped row is highlighted. |
| 3 | Put a kick on squares 1, 5, 9, 13 (the brighter ones), a snare on 5 and 13, and a closed hat on every second square (1, 3, 5…). Then drag along the hat row to switch several off at once. | Each tap lights a square in the track's colour and plays the pad. Dragging switches every square you pass over the same way. Small marks appear on the pattern's block in the timeline (tap + Zoom once if you can't see them). |
| 4 | Tap ▶ Loop pattern (under the grid). | It plays round and round in time, with no gap or stumble at the end of the bar. A red square moves along the grid. The button says ■ Stop loop, and the timeline says "Looping the pattern". |
| 5 | While it loops, add and remove a few hits. | Each change is heard the next time round, without stopping. |
| 6 | Still looping: move Swing to about 25%, then 50%, then back to none. | The hats start to shuffle (every second one comes a little late); at none it's straight again. Kick and snare on the beat don't move. |
| 7 | Tap the hat row's name, then move Row volume down to about 30% and back. | Only the hats get quieter. The line above says "Picked row: A3" (or whichever). |
| 8 | Open hat and closed hat: if your kit's open hat is in a "stops each other" group with the closed hat, put an open hat on square 3 and a closed hat on square 5. | The open hat rings until the closed hat plays, then stops (like a real hi-hat). Without a group, both ring. (Optional: set the group in the Sampler under More ▸.) |
| 9 | Tap ■ Stop loop. Tap Length: 1 bar. | It changes to Length: 2 bars, the block doubles in length, and Bar 1 / Bar 2 buttons appear under the grid. Bar 2 starts as a copy of bar 1. |
| 10 | Tap Bar 2, change a few hits (for example a snare fill on squares 13–16). Loop it. | The grid shows bar 2; looping plays bar 1 then your changed bar 2. The red square moves across both. Tap Length until it says 1 bar: bar 2 goes; Undo brings it back. |
| 11 | Tap Clear bar on a bar with hits. | Every hit in the shown bar goes; the other bar is untouched. Undo brings them back. |
| 12 | Scroll up to Picked clip → Repeats + three times. Scroll up and tap ▶ Play. | The block shows ×4 with lines between repeats; it plays all four in time with no gap. The red square in the grid follows along while the pattern is picked. |
| 13 | Scroll down to Tempo → +1 five times, play; then −1 ten times, play. | The pattern speeds up and slows down with the song; the drums keep their pitch (they don't go higher or lower). |
| 14 | If the song has an edit or a sound file on another track: put the pattern on its own track at bar 1 and play both. | The pattern sits in time with the other clip from start to end, without drifting apart. |
| 15 | Pick the pattern → Copy (under Picked clip). Pick the copy and change its hits. | The copy appears straight after the first. Changing the copy leaves the first one as it was (an A and a B pattern). |
| 16 | Pattern section → + Pad rows → tick two more pads → OK. Then pick a row and tap Remove row. | The new rows appear under the others, empty, and play when tapped. Remove row takes away the picked row; Undo brings it back with its hits. |
| 17 | Undo several times, then Redo the same number. | Each Undo steps back one change (a whole drag counts as one); Redo brings them back. A new change greys out Redo. |
| 18 | Press Back to the Studio screen, then open the song again. | Everything is as you left it: hits, length, swing, row volumes, repeats. |
| 19 | Song → Export WAV → share to Drive → play it on the laptop. | The patterns are in the WAV, in time, with no clicks where hits are cut off. |
| 20 | Add a pattern from a kit with a synth pad (♪). | The synth pads aren't in the list of pads (patterns can't play them yet). Expected for now. |

### A2. Studio layering (v0.1.57)

**Needs:** Phone, headphones; an edit and a kit; an MP3 · **Time:** about 20 min · **Status:** Not tested yet

**Getting there:** First screen → Open Studio → New song → name it → Make it. On the song screen, top to bottom: the timeline, ▶ Play / Start / − Zoom / + Zoom, Undo / Redo / Snap, Picked clip, Picked track (with the add buttons), Tempo, Song.

| # | What to do | What should happen |
|---|---|---|
| 1 | Scroll to Picked track → An edit → pick one of your edits. | "Copying the edit… %" counts up (a few seconds for a 5-minute edit). The clip appears in the top lane from bar 1, and Tempo changes to the edit's BPM. |
| 2 | Scroll up, tap ▶ Play. Tap ■ Stop. | It plays from the amber cursor; a red line moves along and the time counts up. Stop stops at once. |
| 3 | + Add a track (bottom of Picked track). Tap the new lane at bar 1, then A kit pad → a kit → a pad. Play. | A second lane appears in a new colour; the pad's clip lands at bar 1; both play together and start on the same beat. |
| 4 | Pick the kit clip → Repeats + a few times. Play. | The clip repeats back to back in time with the edit. (If the kit wasn't cut by Beat, it plays at its own speed and can drift: the clip's text says its tempo isn't known.) |
| 5 | Tempo → +1 a few times, play. | Everything speeds up together, a little higher in pitch like a record. The picked clip's text says "plays 3.1% faster (a little higher) to match" or similar. |
| 6 | Hold a clip for a moment, drag it, let go. Then Snap: beat and drag again. | A white line shows where it will land; it lands on a bar, then on a beat with Snap: beat. |
| 7 | Picked track: move Track volume and Pan while it plays; try Mute and Solo. | Changes are heard at once. Mute silences the track (its clips go faint); Solo plays only that track. |
| 8 | Picked track → A sound file → an MP3 with a clear beat. | "Reading the file…", "Finding the beat…", then the clip. Its text says "Its tempo is …" close to the song's real BPM, and it starts on a downbeat, in time with the others. |
| 9 | Undo a few times, then Redo. Leave the song and open it again. | Undo and Redo step back and forward; reopening shows the song as you left it. |
| 10 | Song → Export WAV → share to Drive → play on the laptop. | "Saved Exports/<song>.wav"; it plays on the laptop the same as in the app, with no clicks at clip edges. |

### A3. Synth pads: Tone, again (fixed in v0.1.57)

**Needs:** Phone, headphones · **Time:** about 5 min · **Status:** Tested 15 Dec; Tone on Keys did nothing (fixed)

**Getting there:** First screen → Open Sampler → tap a kit → bank B → an empty pad → scroll down to Sound.

| # | What to do | What should happen |
|---|---|---|
| 1 | Sound → Keys. Move Tone all the way left, tap the pad; all the way right, tap the pad. | Left is clearly darker and softer, right clearly brighter, all through the note (not just at the start). |
| 2 | Same with Pluck, and with Pluck at Pitch +12. | Pluck changes more than before; at +12 a dark Pluck is still clearly heard. |
| 3 | Bass and Pad, Tone both ways. | A clear change on each. |

### A4. Editor: more kinds of song, and the grid

**Needs:** Phone, headphones; 4 different tracks · **Time:** about 25 min · **Status:** Partly tested 15 Dec: needs more songs; grid buttons not tried

**Getting there:** First screen → Open Editor → New edit of a file (MP3, WAV, FLAC…) (or New edit of a track from a recording).

| # | What to do | What should happen |
|---|---|---|
| 1 | Make an edit of a drum-machine track (house, electro, hip-hop with programmed drums). | Sections cut where the music changes; repeats get the same letter (A, B, A…); bar 1 is the first downbeat. Note the BPM shown under Beat grid. |
| 2 | Do the same with a live-drums track (funk, soul, rock). | As above. Live drums drift a little: a cut can be up to a beat off late in the track. Note how far off. |
| 3 | A track with a long or beatless intro (strings, pads, talking). | The intro comes out as "Intro" (or one section), and bar 1 of the beat lines up when the drums come in. |
| 4 | A track with a big drop-out (breakdown). | The quiet part is marked "Break". |
| 5 | On one of them, play the edit and listen to whether the beat lines up with the joins. Then try Beat grid: −0.1 / +0.1, −1 / +1, Half, Double. | The BPM changes by that much each time; Half and Double halve or double it. Note whether the joins land better. |
| 6 | Grid −10 ms / Grid +10 ms a few times each. | Joins move a touch earlier or later. Note which way fixed it, if anything was off. |
| 7 | The one is a beat earlier / The one is a beat later. | Bar 1 moves by a beat, and the section cuts move with it. |
| 8 | Find the sections again. | Sections are found again using the current grid. Note whether they're better. |
| 9 | Make a short edit: pick a block, set its join to quick cut, then 1 beat, 1 bar and 4 bars crossfade, playing each from the picked block (▶ From the picked block). | Quick cut: a clean switch on the beat. Crossfades: the two parts blend over that length, staying on the beat, with no dip or jump in loudness. |
| 10 | Fade out at the end: 8 bars. Play the end. | The last 8 bars fade smoothly to silence. |
| 11 | Split, First half, Second half, Shorter, Longer, Earlier, Later on a block (Snap: bar, then beat). | Each does what it says by a bar (or a beat with Snap: beat), and Undo undoes it. |
| 12 | Export WAV → Drive → laptop. | Plays the same as in the app, joins on the beat, no clicks. |

### A5. Sampler: what's left from rounds 1 and 2

**Needs:** Phone, headphones · **Time:** about 25 min · **Status:** Partly tested 15 Dec: hits and BPM need more songs; Notes, Chords, file kits, export not tried

**Getting there:** First screen → Open Sampler. The kit screen, top to bottom: the wave and its buttons, Cut by, Pads (Pads / Notes, banks A B C D, the 16 pads), the picked pad's settings.

| # | What to do | What should happen |
|---|---|---|
| 1 | New kit from a file (MP3, WAV, FLAC…) → a song with a clear drum break → pick 10 s on the break → Chop it. | The kit opens with the wave and cuts. Silence at the start and end is trimmed (grey on the wave). |
| 2 | Cut by Hits; move the fewer/more slider both ways. | Cuts land just before each drum hit (kick, snare), never in the middle of one. More finds hats too; fewer only the big hits. |
| 3 | Do the same on a busier sound: a bit of a song with vocals and bass. | Cuts still land on the main hits; note if it cuts on the vocal instead. |
| 4 | Cut by Beat on the break. Compare the BPM with the same song tapped in Records (or a BPM you know). | Within about 1 BPM. If it's half or double, Half / Double fixes it. |
| 5 | Pick a pad with a sung or played note (not a drum). Tap Notes, play up and down the 16 pads. | Each pad plays that sound higher or lower; nothing sounds out of tune with the rest; the blue pads sound like "home". |
| 6 | − Octave and + Octave; then Chords and play a few pads. | The octave line changes ("Octave: +1 (higher)"); chords sound full and agreeable, not sour. |
| 7 | Match a record… → a track you've used Listen on. Play some notes, and if you can, play the record at the same time. | The notes work with the record (nothing clashes). The kit remembers the record when reopened. |
| 8 | Export pads as WAVs (at the bottom of the kit screen, next to Rename). On the laptop, open Exports/<kit name>/. | A01.wav, A02.wav… one per slice, each starting and ending cleanly (no click), raw (pad settings not applied). |
| 9 | Play some pads, then tap the red Bug button and save the report. | The zip's 30-second sound file has the pads you just played in it. |

### A6. Sample packs

**Needs:** Phone, headphones; a free sample pack zip in Downloads · **Time:** about 20 min · **Status:** Not tested yet

**Getting there:** First screen → Open Sampler → Sample packs and sounds. (Free packs: 99Sounds, SampleRadar, Bandcamp freebies. Download the zip on the phone first.)

| # | What to do | What should happen |
|---|---|---|
| 1 | Import a sample pack (zip) → pick the zip. | Progress, then the pack in the list with a count of sounds. Note how long it took. If it had AIFF files, it says how many it left out. |
| 2 | Open the pack; look at the kinds (kick, snare, closed hat…). | Most sounds are in the right kind. Note any that are clearly wrong (e.g. a kick listed as "other"). |
| 3 | Tap a few sounds; try a kind filter and a search. | Each plays at once; the filter and search narrow the list. |
| 4 | Make a drum kit from this pack. Play bank A. | Row 1: kick, snare, closed hat, open hat; row 2: clap, rim, percussion, shaker; row 3: toms; row 4: cymbals. If the pack had more than 2 minutes of sound, it says some were shortened. |
| 5 | Back in the pack: Pick 6 sounds of different kinds → Make a kit from the 6 picked sounds. | A new kit with those six on pads A1–A6, silence trimmed off single hits. |
| 6 | Licence and read-me files. | The pack's licence or read-me opens (or it says there isn't one). |

### A7. Records, without the decks

**Needs:** Phone; laptop or iPad playing music · **Time:** about 25 min · **Status:** Import works (with the phone locked). Most of the rest not confirmed

**Getting there:** First screen → Open Records.

| # | What to do | What should happen |
|---|---|---|
| 1 | Open three records you know well. | Tracklists are right, split into sides (A1, A2, B1…), and the speed (33/45) is right. Note any that are wrong. |
| 2 | Open a track → Tap along 8+ times → Save. Then Halve and Double. | The BPM shows with a ± that gets smaller as you tap; Save keeps it. Halve / Double change it and can be saved. |
| 3 | Tap BPMs for 5–6 more tracks on different records. Open one → Goes well next. | Up to 5 tracks close in tempo (or at half/double time), closest first, with "works with ✓" or "clashes ✗" where keys are known. |
| 4 | Records list → Tracks by BPM, with a from/to range (e.g. 95–105). | Only tracks in that range, in BPM order. |
| 5 | Listen, phone mic: play a track you've tapped from the laptop speakers, about a metre away. Listen twice. | Both answers within 0.5 BPM of each other, and within 1 BPM of your tap. Not double or half. |
| 6 | Listen to Electric Relaxation (or any swung hip-hop track). | About 98, not about 196 (the doubling was fixed in 0.1.26). |
| 7 | Listen to two tracks you know mix well together; then two you know clash. | The good pair says "works with ✓" in Goes well next and the pitch guide; the bad pair "clashes ✗". |
| 8 | Track → Look up online. Then Discogs → More → Look up BPMs online for tracks without one. | Looked-up BPMs appear marked "looked up" and never replace tapped ones. The lookup runs with a notification. Note how many it found. |
| 9 | If you have a GetSongBPM key: Discogs → More → add it, look up again. | More tracks get a BPM and a key; "BPM data from GetSongBPM.com" is shown. If it errors, send a bug report: the address couldn't be checked from the cloud. |
| 10 | Pitch guide: a track on Deck 1 (playing), another on Deck 2 (cueing). Try deck 1's fader buttons and Swap decks. | The % for deck 2 makes sense (e.g. 95 → 100 BPM says about +5.3%), the smallest range that covers it (±8), a fader picture and words. Swap swaps them. |
| 11 | Put a 45 rpm track on deck 2 next to a 33 track far away in tempo. | Other ways offers "play this 45 at 33" (or similar) with its own key check. |

### A8. Recorder: levels (round 2)

**Needs:** Phone mic; laptop playing music · **Time:** about 20 min · **Status:** Not tested yet

**Getting there:** First screen → Open Recorder → Phone mic. Play songs from the laptop, about a metre away; make the middle one quieter (turn the laptop down).

| # | What to do | What should happen |
|---|---|---|
| 1 | ● Record about 6 minutes: three songs of about 2 minutes, tapping Now playing… at each new song (pick any records). | The clock runs; each Now playing adds a line with the time. |
| 2 | Watch the lines under the meter. | The loudness line moves (quiet / good / loud). About 50 s into song 2: "This record is … dB quieter than the last: bring its channel gain up a little". |
| 3 | Stop → Open it → Even out levels. | Takes a few seconds for 6 minutes; then a list like "0:02:10 Artist – Title: up 6.0 dB" for the quiet song. |
| 4 | Tap the "Hearing: …" button around the second song's start to switch between the original and the evened-out copy. | The evened-out copy is louder overall and the quiet song comes up to match; the change can't be heard happening; nothing sounds squashed or crackly. |
| 5 | Share the evened-out recording (WAV) → Drive → laptop. | Plays cleanly on the laptop. |
| 6 | Record again, picking one of the same records with Now playing. | In its first 50 s: "Last time this record ran … dB quieter/louder than usual". |

### A9. Bug reports, saving and files

**Needs:** Phone · **Time:** about 10 min · **Status:** Steps 1–4 pass (16 Dec), shake included

**Getting there:** Any screen.

| # | What to do | What should happen |
|---|---|---|
| 1 | Shake the phone firmly three times. | The bug report screen opens, as with the red Bug button. |
| 2 | Type a note → save to Drive (folder "Crate bug reports"). | A zip with note, info, log, screenshot and 30 s of sound. |
| 3 | Files app → Music/Crate/Projects → your Studio song's folder. | project.json, an audio folder with clip-1.wav… (and pattern rows), and a versions folder with up to 20 earlier saves. |
| 4 | Music/Crate/Exports. | Your exported WAVs (songs, edits) and zips, each with the right ending (.wav, .zip). |
| 5 | If Crate ever crashes or freezes: open it again. | It offers to save a report of the crash. (No need to make it crash on purpose.) |

## B. Phone, hub and 2i2

No decks needed. A laptop and a 3.5 mm to 2 × 6.35 mm jack cable for some steps.

### B1. 2i2: sound out and in

**Needs:** Phone, hub, 2i2, headphones on the 2i2; laptop + jack cable · **Time:** about 20 min · **Status:** Recorder with the 2i2 all passed (15 Dec). The rest not tested

**Getting there:** Plug the 2i2 into the hub before opening Crate. First screen: the gear panel should list the Scarlett 2i2.

| # | What to do | What should happen |
|---|---|---|
| 1 | Open a song with pad patterns → ▶ Loop pattern; then a kit and play pads; headphones on the 2i2. | Sound comes out of the 2i2's headphones, not the phone, with no crackle, even with two fingers on pads at once. |
| 2 | Records → a track → Listen, with the laptop playing into 2i2 inputs 1–2 (gain set to "Good level" in the Recorder first). | The BPM matches your tap within 0.5, and agrees with Listen through the phone mic. |
| 3 | Recorder → Mixer (2i2) → record 2 minutes → Even out levels → Review the set (with 2 Now playing taps). | Both work on a 2i2 recording as on the phone mic. |
| 4 | Gear tests → Start listening, play music, then tap the red Bug button. | The bug report's 30 s sound has the music from the 2i2 in it (not silence). |

## C. Decks and the WARM2

When the turntables and mixer are back.

### C1. Gear: round trip and the FX loop

**Needs:** Phone, hub, 2i2, WARM2, 2 × RCA to 6.35 mm cables · **Time:** about 25 min · **Status:** Not tested yet

**Getting there:** Cables: 2i2 outputs → WARM2 line in (or FX return); WARM2 record out (or FX send) → 2i2 inputs. 2i2 Direct Monitor OFF. First screen → Gear tests (2i2, delay, pads, other apps).

| # | What to do | What should happen |
|---|---|---|
| 1 | Start listening; play a record. | Both input meters move; no CLIP. |
| 2 | Measure the round trip, through the mixer's line in and record out. | A delay of roughly 10–20 ms, with a strong match and the same answer if run twice (within 1 ms). |
| 3 | Measure the round trip again through the FX send and return. | Similar delay; note the number. |
| 4 | WARM2 manual check: one channel's FX send fully up, return up, music playing, no app running effects (Crate just passing sound through, or nothing plugged into the return). | Write down: does the original sound stay (effect added alongside) or go (effect replaces it)? This decides how Live's effects work. |
| 5 | Save results to your folder. | A results file in Music/Crate/Tests with the round-trip numbers. |

### C2. Records at the decks

**Needs:** Decks, WARM2, 2i2, phone · **Time:** about 30 min · **Status:** Waiting for the decks

**Getting there:** First screen → Open Records.

| # | What to do | What should happen |
|---|---|---|
| 1 | Listen to a record playing on a turntable through the mixer and 2i2, at 0% pitch. | Within 0.5 BPM of your tap. Electric Relaxation: about 98.2. |
| 2 | Pitch guide for a real mix: set deck 2's fader where it says. | The two records play at nearly the same tempo: the beats stay together for 15 s or more without touching the fader. |
| 3 | Check the fader words against the AT-LP140XP ("about a third of the way from the middle towards +"). | The words match where the fader really needs to be (note how far off). |
| 4 | Trainer → New round → match deck 2 by ear → enter where the fader ended up. | A score and "slips by a beat every N seconds" that matches what you heard. |

### C3. Recording a real set, and set review

**Needs:** Decks, WARM2, 2i2, phone · **Time:** about 45 min · **Status:** Started 19 Dec: the graphs show (the user wants to understand them better before marking). A two-record recording, tapping only the first: the second record (a different tempo) wasn't spotted. Levels didn't need evening out (retest later)

**Getting there:** First screen → Open Recorder → Mixer (2i2).

| # | What to do | What should happen |
|---|---|---|
| 1 | Record a set of 4–5 records, tapping Now playing… as each goes on. Let one blend drift on purpose. | Recording runs with the screen off; the tracklist has each record at the right time. |
| 2 | Stop → Open it → Review the set. | About a minute. Each record gets a tempo; each blend a green/amber/red graph. |
| 3 | Check the tempos, and "played at" for records with a saved BPM. | "Played at about +1.2%" is close to where your pitch fader was. |
| 4 | Look at the blend you let drift. | The graph goes amber or red when you heard it come apart, and the advice ("about −0.3% on the incoming deck") is the right way round. |
| 5 | Record two records played in full (3 minutes or more each, at different tempos: don't match them), tapping Now playing… only for the first. Review. | It spots the change ("? The tempo changed here…") and suggests the second record among up to 5. |
| 6 | Save … BPM to Records for a record you played at 0%. | The track's BPM updates in Records. |
| 7 | Even out levels on the set; share it to Drive; Share the tracklist (for Mixcloud). | Evened-out WAV sounds even and clean; the tracklist reads "0:00  Artist – Title" lines, music only. |

## D. Push 2

When the Push 2 and its power supply are to hand.

### D1. Push 2: gear test

**Needs:** Push 2 with its power supply, hub, phone · **Time:** about 15 min · **Status:** Tested 19 Dec: pads, lights, soft and hard hits, buttons all work (timing number not noted). Pads stopped when the phone locked (fixed in v0.1.109: the screen stays on with Push 2)

**Getting there:** Push 2 on its own power, USB into the hub. First screen → Gear tests → Connect Push 2.

| # | What to do | What should happen |
|---|---|---|
| 1 | Connect Push 2. | No USB permission prompt. Push 2 goes into User mode; pads light in four coloured quarters. |
| 2 | Hit pads softly and hard. | The four test sounds play; soft hits are quieter; pads flash white while held. |
| 3 | Reset pad timing, then 20 hits on Push 2. | The Push timing is shown separately from the screen pads. Expect about 5–10 ms (screen pads were about 13–15 ms). |
| 4 | Press other buttons. | Each shows its number on screen (for later mapping). |

### D2. Push 2: Sampler

**Needs:** Push 2, phone, headphones · **Time:** about 20 min · **Status:** Tested 19 Dec on v0.1.111: all work. Knob order didn't match the screen, and locking the phone by hand left some pads lit (both changed in v0.1.113)

**Getting there:** First screen → Open Sampler → open a kit (Push 2 connects by itself).

| # | What to do | What should happen |
|---|---|---|
| 1 | Play all 64 pads. | A bottom left, B bottom right, C top left, D top right, lit in the bank colours, white while held; velocity works. |
| 2 | Turn the first six knobs after hitting a pad. | Pitch, volume, pan, filter, attack, release of the last pad played change (the same order as the knobs on the phone), and the phone screen follows. |
| 3 | Hit a synth pad (♪), turn knobs 7 and 8. | Tone and Character change. |
| 4 | Note button; play; Octave up/down; Scale (chords); Session to go back. | Notes in rows like Push's own layout, home notes blue, others dark grey, green while held; octave and chords work; Session returns to pads. |

### D3. Push 2 with the phone locked (new in v0.1.118)

**Needs:** Push 2, phone, headphones (or the 2i2) · **Time:** about 10 min · **Status:** Not tested yet

**Getting there:** First screen → Open Sampler → open a kit (Push 2 connects by itself).

| # | What to do | What should happen |
|---|---|---|
| 1 | Pull down the phone's notifications. | "Crate: Push 2 is playing" and the kit's name. (If the phone asks to allow Crate's notifications, allow them.) |
| 2 | Play a few pads on Push 2, then lock the phone with its side button. | The pads stay lit and keep playing, with no gap. |
| 3 | Still locked: press Note on Push 2 and play; Session to go back; turn the first knob. | Notes and pads both work; the knob changes the sound (the phone shows it when you unlock). |
| 4 | Unlock the phone. | The kit screen is as you left it; Push 2 carries on without reconnecting. |
| 5 | Lock again, then unplug Push 2 from the hub; unlock. | The notification goes away; the kit's Push 2 line says Push 2 unplugged. |
| 6 | Plug Push 2 back in, then go back out of the kit (Back). | Push 2 goes dark and the notification goes away. |

## Other things to remember

- Spotify can't be recorded (checked 11 Dec, as expected).
- The repository is public: make it private if the plan and code shouldn't be visible.
- Discogs token and GetSongBPM key: kept on the phone only, never in chats or files.
