# Status

Update this at the end of every session.

## Where we are
Planning is done. No app code exists yet.

## Next: Session 1, Setup
Start only when the user says go.
- GitHub repository (the user has an account) and a GitHub Actions build that produces a signed APK as a release.
- Signing key stored as GitHub secrets.
- A near-empty app with the bug report button and the saving foundations (see CLAUDE.md).
- Installed on the Pixel, then a second build installed over it to prove updates work.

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

## Note for Session 1
The work laptop has no git or GitHub CLI. Preferred route: run the build sessions in Claude Code on the web, working on a private GitHub repo, so nothing is installed on the laptop.
