Repo: ahurstwilson/crate (my Android music app, Crate). Start from the latest main.
Read CLAUDE.md, then STATUS.md, before anything else, and follow their rules.

Go: two parts today. Part 1 is the main one; part 2 is small and can be done alongside it. Testing carries on tomorrow, so I'd like both ready to try on the phone then.

## Part 1: stems, research and a first trial

What I want to find out: can the Pixel split a song from my recordings into stems (drums, bass, vocals, the rest), how long does it take, and how good do they sound? Stems are the base for later ideas in STATUS.md (stem DJing on Push 2, "What's playing here?", remixing in Studio), so I want a real answer before planning those.

Research first, then tell me in plain words before building:
- Which free models can run on the phone, offline (for example Demucs, Open-Unmix, Spleeter or newer ones), their licences, how big they are to download, and how they're likely to sound. Prefer one I can use for personal use without an account or a server.
- How it would run on the Pixel 10 (for example ONNX Runtime or LiteRT), roughly how long a 5-minute track would take, and whether the phone gets hot or the battery drains fast.
- Whether the model can be a separate download (into my Crate folder) rather than making the app much bigger.
- If nothing is good enough on the phone, say so and suggest the next best way (I'd rather not use a paid service or send my music anywhere).

Then build a bare trial, if the research says it's worth it:
- Where: Open Crate (your recordings) → open a recording → a new "Split into stems…" button. Pick one track from the tracklist (or a stretch of the recording if it has none).
- It splits that track and saves 4 WAVs: drums, bass, vocals, other, in Exports/<recording name>/stems/<Artist – Title>/. Originals never change.
- Show progress and an estimate of time left; keep the screen on; a Stop button. Say how long it took when done.
- On the same screen: play each stem on its own, and all four together (to hear if anything is lost).
- Log the time taken and the phone's temperature in a way that ends up in bug reports.
- Keep it simple: a first version for listening tests, not the full stems feature.

## Part 2: sliding between pads in Notes mode

Today a pad only sees a finger land and lift, so sliding across the pads does nothing.
- In the Sampler's Notes mode, sliding my finger onto another pad lets go of the old note and plays the new one, so I can run up and down the notes.
- Pads mode stays as it is (drums are too easy to set off by accident).
- Two fingers sliding at once should each work on their own.
- The pads light as they play (as now).

## How I work (from CLAUDE.md)
One part at a time; a first version, kept simple; plain words, no theory words; build in the cloud (GitHub Actions), tests in every build; work on a claude/ branch and don't release to main until I say go. If something needs my decision first (for example which stems model, or a big download), ask me before building it.

## At the end
- Add test rounds A19 (stems trial) and A20 (sliding between pads) to docs/testing_data.py, with "Getting there", and add them to my fill-in page "Crate test rounds" (slug b4833500-fbb4-464c-928d-a1cb963c197a) with drawings of the screens like the other rounds, keeping my saved marks. Rebuild TESTING.md and the PDF.
- Write up the stems research in STATUS.md (what was found, what was chosen and why, timings on the phone to check in testing), and update STATUS.md generally.
