# Setup/checklist integration review

## Dependency and publication

Branch `feat/sync-setup-checklist` builds on TFA PR #24 head `e5b173a`
and upstream `plugin-hub-submission` `df38f97`, preserving Steph's changes.

This separate Setup PR targets `plugin-hub-submission` and
**depends on https://github.com/0xJeu/pb-tracker-sync/pull/24**. Until #24 merges,
its diff necessarily includes that prerequisite. Do not describe it as an
independent Setup-only diff. Do not rewrite or publish #24 from this worktree.
`TFA_REVIEW.md` is the inherited prerequisite review, not the scope of this PR.
Obsolete local `TFA_TESTING.md` was deliberately excluded.

## Included behavior

- Setup tab with compact collapsed source disclosures and dash-list guidance.
- Account quest/Construction checks are advisory, not PB upload filters;
  valid captures override unavailable presentation. Unknown is not success.
- Per-source success requires acknowledged POST and same-backend player-ID
  GET read-back containing every expected record at equal-or-better times.
- Explicit no-record reads are optional; unread, malformed, pending and failed
  sources are not fabricated green. Success chat follows verified new credit.
- Direct ToB/ToA readers use personal fields and a mode-refresh capture gate.
- Precise timing varbit 11866 drives Setup guidance, on-screen overlay and
  once-per-login chat. Copy says `Settings (Game settings) > All Settings`.
- Local run tasks force localhost:3001; walkthrough additionally suppresses
  cached login/chat refill and uses a fresh checklist session, without deleting
  backend records. Normal run still uses the configured backend.
- TFA parser handles separate table subtrees, offscreen cells, unrelated
  Completions (Practice) counts and Dreadnoth's short label. Practice timers
  remain excluded; keys retain canonical `fractured archive`.

## Overlap decisions

Three-way integration used `0b21237` as the common TFA reference, not whole-file
replacement from the old dirty baseline. Upstream merged cleanly first.
Setup integration then required four plugin conflict resolutions and one
SyncClient resolution; parser-test overlap merged automatically.

Preserved Steph's bare Fractured Archive chat PB restoration exactly; labelled
encounter/team-size records still come from explicit sources, never inference.
Preserved upstream phase/delve leak guards, reasonable-time filtering, recovery
gate and skipped-only diagnostics. `syncAt` accepts skipped diagnostics so a
captured POST backend cannot drop the upstream diagnostics payload. All normal
SyncClient paths still resolve through the local-test endpoint override.

## Same-account relogin race fix

Logout and shutdown invalidate pending tracker tokens before clearing active
scope. Invalidation and confirmation synchronize on the same tracker monitor.
A transient login generation is captured before asynchronous GET, checked with
scope/owner before confirmation and again for queued chat. Generation is not
part of the persisted timestamp key. Completed timestamps survive logout;
old pending responses cannot credit a subsequent login with the same scope.

Regression tests cover delayed same-account responses, no stale confirmation
or generated feedback, replacement pending tickets, queued-chat generation
expiry, stale failures and retention of legitimate persisted timestamps.
The original running test build does NOT contain this race fix.

## Verification and remaining checks

JDK17 Gradle `test previewChecklist` passed after compact-tab integration:
**275 tests, zero failures/errors/
skips**. Disposable loopback HTTP tests cover POST/GET success versus dropped
records and prove captured endpoints are used despite differing settings.
Interceptor tests cover combined and skipped-only diagnostics. Existing
upstream guard tests pass. Offline Setup PNG inspected; no game launched here.
Gradle reports existing deprecation and unchecked-test warnings.

George reported that the local tests went well and approved the compact tabs
after reviewing this integrated test build. Actual local server read-back
confirmed 57 Adventure Log PBs plus six precise TFA overall records (sizes 2–7).
Do not extrapolate that to every encounter/team size, all ToB/ToA modes,
account/backend transitions, or all less-qualified account requirements.
Local records were preserved throughout client restarts.
No production storage/read-back, browser leaderboard, deployment or Plugin Hub
publication was verified here. HTTP checks are fixtures, not production proof.

Late steering: lead applied the compact four-tab single-row change through
CompactPluginTabs.java, SidePanel and the offline preview, with a regression
covering widths 225/230/280/320, all selections, label fit and click hit areas.
No other UI layout expansion is included.

Potential behavior limitations: conservative unknown layouts fail closed;
precise timing is observed, never changed; requirements cannot prove a POH log
exists; source timestamps are local history, not proof against later server
deletion. Partial source payload rejection stays unconfirmed rather than green.
