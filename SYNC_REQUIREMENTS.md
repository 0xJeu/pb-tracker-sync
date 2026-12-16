# Setup checklist: requirements and eligibility

Local implementation notes, checked December 15, 2026. No account information
from these checks is uploaded. The existing PB collection/confirmation remains
the source of green sync timestamps; expanding a dropdown never marks a sync.

## Adventure Log

- Own POH, Achievement Gallery: level80 Construction (boostable), 200,000 coins.
- Mahogany adventure log: level83 Construction (boostable), 3 mahogany planks,
  2 papyrus, 1 enchanted gem; hammer and saw. Higher-tier logs are cosmetic.
- Standard minimum boosted route: base75, +5 spicy stew for the room and the
  crystal saw's +3 for the furniture. Crystal saw does not apply to room
  construction. Boosting items have their own unlocks; possessing a level does
  not prove those items or an existing room/log are available.
- Once built, reading is not gated on still having boosted83 Construction.
- Read **your own** log's **Counters** page. Another house owner's log exposes
  that owner's data; it is deliberately not accepted for your account.

Evidence:
[Adventure log space](https://oldschool.runescape.wiki/w/Adventure_log_space),
[Achievement gallery](https://oldschool.runescape.wiki/w/Achievement_gallery),
[Construction training](https://oldschool.runescape.wiki/w/Construction_training).

## Encounter guidance

- CoX: access Great Kourend/Mount Quidamortem. Gear/combat recommendations are
  not hard sync gates. Current collector uses the owned Adventure Log.
- ToB: Priest in Peril for Morytania. A Night at the Theatre completion is not
  mandatory for raid entry. Direct Personal scoreboard and owned Adventure Log
  collectors are supported; the board does not require Construction.
- ToA: Beneath Cursed Sands completion. Its listed skills include62Agility,
  55Crafting and55Firemaking. Direct Personal scoreboard and owned Adventure Log
  collectors are supported; the board does not require Construction.
- TFA: While Guthix Sleeps and the introductory miniquest into its lobby.
  Personal Completion Time column from Alliance records; never global/daily
  values. Local read-back verified six overall team-size records; the full
  encounter/team-size matrix still needs explicit in-game coverage.
- Doom: The Final Dawn completion, then personal timed delve scoreboard.
- DT2 bosses: access can occur during the quest, so IN_PROGRESS is UNKNOWN,
  not locked. NOT_STARTED can be marked unavailable; completed unlocks rematches.
  Starting an awakened fight requires an orb after quest completion, but an orb
  is not needed merely to read a previous awakened PB.

Evidence:
[CoX strategies](https://oldschool.runescape.wiki/w/Chambers_of_Xeric/Strategies),
[Theatre of Blood](https://oldschool.runescape.wiki/w/Theatre_of_Blood),
[Tombs release](https://oldschool.runescape.wiki/w/Update:Tombs_of_Amascut),
[TFA strategies](https://oldschool.runescape.wiki/w/The_Fractured_Archive/Strategies),
[Alliance records](https://oldschool.runescape.wiki/w/Alliance_records),
[Doom strategies](https://oldschool.runescape.wiki/w/Doom_of_Mokhaiotl/Strategies),
[Forgotten Four](https://oldschool.runescape.wiki/w/Boss#The_Forgotten_Four),
[Awakener's orb](https://oldschool.runescape.wiki/w/Awakener%27s_orb).

## Safety and summary semantics

`SyncRequirements` is an advisory display model, never an upload filter.
Account checks use real Construction and five known quest states on the client
thread after login warm-up. Missing quest/skill data and special worlds remain
unknown. They must not silently hide a source or claim a completed sync.

Known impossible building/encounter access may gray out an unvisited source.
Previously confirmed PBs or pending/failed valid captures override the gray
presentation, so legitimate historical records can still be read and uploaded.
Construction>=75 only permits checking/building; it never asserts the POH log
exists. Current raid log sources explain this distinction in their disclosures.

Summary counts supported sources only. Unknown/unread/error/pending rows still
need attention. Confirmed greens are complete. Actual source reads with no PBs
and known unavailable rows are optional/gray. Green **All up to date** requires
at least one confirmed sync and no remaining applicable source. An all-skipped
account receives a neutral message, not a fabricated green success. This is
saved local source history, not an assertion that a later server wipe cannot
have happened.

This addition does not automatically reset local or production records.
Restarting the walkthrough uses a new local checklist session but
does not delete the memory API's records; only an explicitly authorized API
reset should discard any further test data.
