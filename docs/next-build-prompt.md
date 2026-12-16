Repo: ahurstwilson/crate (my Android music app, Crate). Start from the latest main.
Read CLAUDE.md, then STATUS.md, before anything else, and follow their rules.

Go: two parts, one at a time, in this order. Finish and test-build part 1 before starting part 2.
1. A new look for the whole app (a "retool").
2. The radio show builder (see STATUS.md → Ideas to look into).

## Part 1: the new look

The design options are on this page: https://claude.ai/artifact/BQh6hq1Exd22Nk5Z3RbBWs (slug 544a346d-416d-4e37-ad1c-8ba39c46933c). Read it first.

What I want: something in the middle of look 1 and look 2.
- Keep the general look of **look 1, Tidy dark**: the dark screen, things grouped into cards, choices like Pads / Notes as one row of joined buttons (the picked one filled), more space, one text size for help lines, round-cornered buttons, the red Bug button in the top corner. Use its colours: the blue for home, amber for what's playing.
- Take the **round knobs from look 2, Hardware**: a round knob with an amber arc showing how far it's turned and a pointer, the name under it. Use knobs where the app has sliders for sound settings (for example Pitch, Tone, Character, Volume, Pan, Filter, Attack, Release, Swing, and the pedals' knobs). Turn a knob by dragging up or down; show its value while turning. Keep them big enough to hit (at least 44 dp) and easy to set back to the middle.
- Look 2's glowing pads are fine to borrow a little of (a soft glow on home and playing pads), but no amber display strip.

Rules:
- Put the look in one place in the code (colours, text sizes, spacing, buttons, cards, knobs, pads, the piano), and make every screen use it. No screen-by-screen copies, so it can be changed in one go later.
- Every screen: the first screen, Records, Recorder, Sampler, Editor, Studio, Gear tests, bug report.
- Change how things look, not where they are or what they're called: same buttons, same names, same order, so the test rounds still make sense. Where a slider becomes a knob, say so in the test round.
- Keep it simple: a first version. Older songs, kits and files are not touched.

## Part 2: the radio show builder

As noted in STATUS.md: tick vinyl recordings from a list and the app lines them up; record my voice with the phone straight onto a second track; the music goes down by itself when I talk. This is the plan's Studio "show mode". Build it in the new look.
- Pick several Recorder recordings (or tracks from their tracklists) with ticks; they go onto a Studio track end to end, with crossfades between them.
- Record my voice with the phone's mic onto its own track while the show plays (the 2i2 later). Measure the recording delay once so the voice lines up.
- The music dips under the voice on its own, and comes back up when I stop talking.
- Retakes: record a link again without losing the old one.
- Export WAV as now. Mixcloud upload is later.
- Suggest sensible starting values (crossfade length, how far the music dips) and let me change them.
- If something needs my decision first, ask me before building it.

## How I work (from CLAUDE.md)
One part at a time; a first version, kept simple; plain words, no theory words, no key or chord names outside the piano; build in the cloud (GitHub Actions), tests in every build; work on a claude/ branch and don't release to main until I say go.

## At the end
- Add test rounds (A15 for the new look, A16 for the radio show builder) to docs/testing_data.py, rebuild TESTING.md and the PDF with docs/make_testing.py, add the rounds to my fill-in page (Crate test rounds, slug b4833500-fbb4-464c-928d-a1cb963c197a, keeping my saved marks), and update STATUS.md.
- **Note for later, not to build now:** once the look is in, I'd like a **design library** built: one reference page with the look's colours, type, buttons, cards, knobs, pads and the piano, so we can look at how to make everything come together across the app. We may allow some **customisation** later (for example the accent colour, light or dark, pad colours). Don't build customisation now, but keep part 1's "one place" so it could allow it. Add this to STATUS.md under "Ideas to look into".
