# TFA personal-record tracking — review handoff

This PR is **TFA only**. It deliberately excludes the new Setup checklist,
eligibility checks, requirements dropdowns, success colours and new ToB/ToA
board readers. Those remain in George's separate local worktree for later testing.

## Record matrix

Read the **Personal** completion-time column directly from the in-game
Alliance records scoreboard (Alliance Log), not the bare chat PB.
Capture team sizes **1, 2, 3, 4, 5, 6, 7 and 8**, independently for:

- Overall raid completion
- Archive Guardian
- Ezekiel
- Bork and the Smorks
- Moia
- Dreadnoth the Jellied
- The Dagon'hai
- Xarth
- Ocellus

That is 72 possible personal records; absent times are not fabricated.
Global, Global Today, World Today and practice values are not personal PBs.

Canonical keys match the site's existing `fractured archive` namespace:

```
Fractured Archive - Fastest Overall (3 player)
Fractured Archive - Ocellus - Fastest Overall (3 player)
```

The existing Adventure Log collector also remains available: explicitly labelled
TFA Counters records are normalized to the same keys. This does **not** assume
that the Adventure Log exposes all 72 records; the direct scoreboard is the
primary source for the full matrix. Unlabelled chat must never be guessed into
an encounter or team size.

## Implementation

- Validate visible labelled Personal-column cells; unknown layouts fail closed.
- Require fractional time precision, skip dashes, zero and invalid values.
- Cache per RuneLite account profile, retaining faster values.
- Include captures in existing manual/login bulk sync; auto-sync when enabled.
- Keep TFA in one raid category, with encounter and team-size choices.
- `!pbr tfa`, `!pbr tfa solo` and `!pbr tfa 3` select overall records,
  never a shorter encounter time.
- Preserve the website's existing legacy bare overall record.

## Verification and merge gate

Automated parser tests use synthetic widget-cell fixtures. They cover all 72
keys, Personal vs global separation, precision, invalid/practice layouts,
grouping, lookup and Adventure Log key compatibility.

**The actual populated scoreboard layout has NOT been verified in game.**
Review this as a draft, not a production-ready release. Before merging:

1. Use a disposable local backend and configure the development client's API
   URL to it. Normal `gradle run` can use the saved production endpoint.
2. Open Alliance records, check Personal values for Overall and every encounter
   with existing PBs; scroll through team sizes 1–8.
3. Compare exact fractional values and labels against backend read-back.
4. Test auto-sync off followed by manual sync, reopening, and account switching.
5. Read the player's own Adventure Log Counters and compare any TFA entries it
   actually exposes. Do not infer missing sizes/encounters from chat.

The companion website/backend PR adds matching strict validation and selectors.
Deploy the compatible backend before releasing the plugin to users.
No production records are reset or migrated by this PR.
