# TFA guided manual sync

Follow-up to Setup PR #27 (which depends on TFA PR #24). Merge/reconcile those
first; this change does not replace their implementation or Steph's guards.

## Player flow

1. Enable precise timing in **Settings (Game settings) > All Settings**.
2. Open Alliance records. The plugin shows a passive progress overlay while
   the scoreboard is open, plus the same progress under Setup > TFA.
3. Select Overall and encounter tabs **yourself**. Loaded team-size rows are
   read without scrolling; leave each tab open for reading and verification.
4. Read the status: **Open tab**, **X/8 sizes read**, **Awaiting sync**, **Synced**,
   or **No records**. Empty is not inferred from a missing or hidden row.
5. All nine sections must be checked before Setup considers TFA complete.

Guides default to center-right within the current game canvas, avoiding the
Alliance Log and main Settings panel. If space is insufficient they try nearby
free space; if none fits, use the same instructions in Setup. Saved Alt-drag
positions override automatic placement. The local-only walkthrough accepts
`-PresetGuidePositions=true` to reset just these two overlays for testing.

## Evidence and safety

- Reads loaded rows within non-hidden, known Personal-column tables, using
  layout coordinates independently of scroll clipping. No simulated input,
  `menuAction`, server-action scripts, forced tab selection or widget unhiding.
- Loading-spinner placeholders are ignored. Rounded, invalid, unknown,
  or ambiguous values do not become PBs or confirmed-empty evidence.
- Explicit dashes count as empty rows. A section is empty only after all eight
  team-size rows are read as dashes. No upload is fabricated for an empty tab.
- Every positive row needs same-account/backend server read-back at an
  equal-or-better time before its section can count as checked.
- Normal-session history uses bounded, hashed-scope read/empty/verified masks;
  it does not persist invented PB values or raw account identifiers. Fresh
  positive reads require verification again. Local walkthrough sessions still
  start fresh without deleting backend records.
- Auto-sync-off captures accumulate across tabs for the manual sync action.
- Endpoint changes and account switches rearm capture rather than allowing the
  previous scope's duplicate guard to suppress the new scope.
- A green saved-record chat message includes TFA setup progress, so a partial
  save does not imply every section was checked.

## Encounter-picker bug

`BossesTab.setBosses()` previously rebuilt only the boss picker, not the active
raid's encounter controls. New records therefore existed on the backend but
did not appear in the already-open TFA options.

It now refreshes those choices without navigating away, preserving the chosen
encounter/team-size raw key and highlight without redundant leaderboard loads.
TFA uses one full-width **Encounter** dropdown, with room for all nine choices,
instead of a row of long buttons. Other raids retain their existing controls.
TFA encounter PBs also remain visible when generic Overall/Room filters would
otherwise hide their internally labelled Fastest Overall records.

## Verification and remaining manual checks

Automated tests cover observations across scrolls, explicit empties, missing
rows, read-back failures, scope isolation, persisted history/corruption, updated
positive values, overlay states/visibility, partial Setup summaries, and live
picker choices changing from two to three to nine encounters at sidebar width.
The actual rendered overlay was inspected offline.

The new guide has **not** yet been verified in game. Before release, test:

- Open/close the scoreboard; guide appears/disappears without blocking input.
- Open each encounter without scrolling; verify all loaded sizes, including
  eight-player dashes, count toward progress. Verify Bork's short header.
- Test a genuinely empty section and a partially loaded/clipped section.
- Turn auto-sync off, read multiple tabs, then manually sync them all.
- Check the Encounter dropdown updates while already viewing TFA.
- Switch accounts/backends, restart, and verify progress remains scoped.

Unknown/spoiler-hidden section headings deliberately remain unconfirmed rather
than guessed. Saved history is not a live check against later server deletion.
No production reset, deployment or Plugin Hub release is part of this PR.
