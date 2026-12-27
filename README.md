# RoyalLevels

One overall level for Paper servers running eco. Players earn level XP once for each milestone they reach
anywhere on the server (a skill level, a collection tier, a minion tier, anything with a placeholder or a
libreforge trigger), and the level pays rewards the same way an EcoSkills skill does.

Requires eco (libreforge is bundled). Works on its own, and reaches further with PlaceholderAPI, the Eco
plugins and RoyalSkyblock (one level per profile).

## How it works

- A **track** is one number the plugin watches for each player, split into tiers. Each tier pays level XP
  once. The file is shaped like an EcoCollections collection, plus `value` or `count-methods`, and `tier-xp`.
- RoyalLevels stores only the **highest value** each player reached on each track. XP and level are worked
  out from the config, so a tier is never paid twice, losing progress never costs XP, and a changed
  `tier-xp` or a new track is right for everyone on their next join or `/royallevels reload`.
- **Read tracks** (`value: "%ecoskills_mining%"`) work with any placeholder and backfill: a player who
  already has the progress gets the XP on their first join, with one catch-up line instead of a message per
  tier. They are read on join, every `levels.read-interval` seconds and one tick after any `update-triggers`.
  A reading that is not a plain number is ignored, with one line in the console per track.
- **Counted tracks** (`count-methods:`) count libreforge triggers, like EcoSkills `xp-gain-methods`. They
  only know what happened while the plugin was installed. `count-type: highest` keeps the highest single
  count instead of the sum, for triggers whose value is already a tier.
- Bonus XP from the `give_level_xp` effect, the API or `/royallevels give` is stored on its own.
- The level comes from `xp-formula` or `xp-requirements` in `config.yml`, exactly as in an EcoSkills skill.
  With `keep-level-on-xp-loss: true` (the default) a level never goes down.

## Files

| File | Shaped like | Holds |
|---|---|---|
| `config.yml` | an EcoSkills skill | curve, `rewards`, `level-up-effects`, `placeholders`, `reward-messages`, menus, messages |
| `tracks/<id>.yml` | an EcoCollections collection | `value` or `count-methods`, tiers, `tier-xp`, `tier-up-effects` |
| `groups/<id>.yml` | an EcoCollections group | the pages of the level menu |
| `rewards/<id>.yml` | an EcoSkills effect | permanent libreforge effects scaled by `%level%` |
| `lang/english.yml` | eco language file | command messages, leaderboard text |

Every folder has an `_example.yml` with every option explained. The id is the file name. Subfolders are fine.

## Ready-made tracks

The tracks that come with the plugin are only examples. One that reads a plugin you don't have, such as the wheat
collection without EcoCollections, does no harm: it just does not move, and you can delete its file.
`/royallevels generate` writes the rest for you: one track for every EcoSkills skill, EcoCollections collection, EcoJobs job, EcoPets pet and EcoMinions minion tier on
the server, and for the RoyalSkyblock island level, the bank (RoyalSkyblock or RoyalBank), RoyalSacks,
RoyalContests and RoyalGarden (Garden level, visitors served and the milestones of every crop).
`/royallevels generate <source>` does one of them.

- It never changes or replaces a file, and skips anything a track already watches, whatever that track is called.
- `generate:` in `config.yml` sets the `tier-xp` it writes for each source.
- Nothing counts until `/royallevels reload`, so you can look the files over and change them first. After that
  everyone gets the XP for what they already have, and levels do not go back down.
- EcoMinions has no placeholder for a minion's tier, so those tracks count from the moment they are loaded.
- RoyalBank, and versions of RoyalContests that count per player, are left out on a server with RoyalSkyblock: every
  new profile would be paid for the past.
- RoyalGarden needs version 2026.52 or newer, where every profile has its own Garden, and PlaceholderAPI. If you turn
  Garden levels off in its `levels.yml` later, delete `garden_level.yml` first: without levels, everyone counts as
  being at the highest one.
- A pet that can be withdrawn as an item keeps its level in it, so one pet could pay every player who holds it.
  Those pets are left out too.

If a track does not move, `/royallevels inspect <player> <track>` shows what its placeholder reads, the number
RoyalLevels makes of it, what is stored and why it stays where it is. Without a track it lists the ones that
cannot move.

## What to do next

The compass in the main menu (`gui.next-steps` in `config.yml`) lists the tracks the player is closest to a new tier
on, and `%royallevels_next_1%` to `%royallevels_next_10%` show the same lines anywhere else. For EcoSkills, EcoJobs,
EcoPets and EcoCollections it knows how far the player is into the next level. For another plugin whose placeholder
only gives whole levels, `value-progress` in the track file can name one that tells.

## Offline players

`/level <player>` and `/royallevels give`, `set` and `reset` also work for a player who is offline, and use the profile
they last played. The change is saved at once and carried out when they next play that profile, or within
`leaderboard.update-interval` seconds if they are on another server of the network. Until then `/level <player>` already
shows it, but the leaderboards do not, except that a reset takes them off right away. This needs the database, and a
player who has joined since RoyalLevels was installed.

## RoyalSkyblock profiles

There is nothing to set up. Without RoyalSkyblock every player has one level, and nothing in this part applies. With
RoyalSkyblock 2026.52.2 or newer, every profile has its own level, stored in eco player data, which RoyalSkyblock keeps
per profile. Level-up effects run once per player across all profiles when `level-up-effects-per-player: true`, so a
second profile cannot farm the same coins. Deleted profiles leave the leaderboard, and a member who leaves a coop or is
removed from it no longer ranks with its profile.

**While RoyalSkyblock is switched off, missing or too old on a server that used it, levels are closed.** Nobody can tell
then which profile a player is on. Nothing is lost, and the console says what is wrong.

**Adding RoyalSkyblock to a running server.** The RoyalSkyblock version after 2026.52.3 moves what eco stores for a player, their level included, to
their first profile (`profiles.take-over-eco-data` in its config; on a database that several servers share it only does so when that is `true`).
With an older one everyone starts at zero, so update it first. The
player's place on the leaderboard, their progress in the running season and changes that staff made while they were offline
go along. A level that was not moved can be moved later with RoyalSkyblock's `/is admin ecodata <player>`, and the rest
follows by itself then. Until a player is back, the leaderboard shows the level they had.

**Removing RoyalSkyblock for good.** Levels stay closed until you confirm it with `/royallevels skyblock-removed confirm`
and restart. This counts for all Royal plugins of the server. **Only confirm when no server on that database runs
RoyalSkyblock any more.** Without RoyalSkyblock the levels on profiles can't be
reached, so everyone starts with what eco stores for the player. `/royallevels hand-back <player>` shows the best level they had on a
profile, for `/royallevels set`, and lets them have season rewards that waited on one. When a season was running, use it again after that has ended.

Only `level-up-effects` run once per player. `tier-up-effects`, `completion-effects` and the `level_up_overall`
and `tier_up_track` triggers run on every profile, so don't give tradeable items or coins there: a new profile
would earn them again.

## Leaderboards and seasons

`/level top [level|ironman|season] [page]`. The level board ranks each player's best profile, the Ironman
board their best Ironman profile, and the season board the most level XP gained on one profile since
`/royallevels season start <name>`. Seasons never touch levels or rewards.
The season board only counts progress made while the season runs: XP earned between seasons, from a new track's
first reading, from a changed `tier-xp`, or from `/royallevels set` and `settrack` is left out. XP from `/royallevels give` does count,
since other plugins use that command to hand out rewards. On a network, the other servers notice a new season with
their next leaderboard update, so XP earned there in the first seconds is not counted. `storage` in `config.yml`
selects SQLite (default) or MySQL. When a season ends its standings are final and kept: `/level top season <name>`
shows them, even after a profile is deleted. Only `/royallevels reset` takes a player out of them. Boards update every `leaderboard.update-interval` seconds (10 by default).

`season-rewards` in `config.yml` lists effects for the final positions. A player gets the reward once, on the
profile they placed with: at once if they are on it, otherwise when they next are. If that profile is gone, or
the season is from before RoyalSkyblock, any of their profiles that isn't Ironman will do. A season that ended while the list was empty pays nothing later.

`seasons` in `config.yml` starts and ends seasons on set dates, in the server's time zone. Each one starts once, so
a season you end by hand after its start date stays ended, and one that starts while another runs ends that one first.

On MySQL 8 with a password user, `storage.mysql.properties` needs `allowPublicKeyRetrieval=true` (the default
for new installs; an existing `config.yml` keeps its own value). If the database cannot be
opened, levels and profiles keep working, but the boards and seasons are off and, with
`level-up-effects-per-player` on, level-up effects are held back (not lost) until a restart with the database
reachable pays them.

## Commands

| Command | Permission | |
|---|---|---|
| `/level` | `royallevels.command.level` | open the level menu |
| `/level <player>` | `royallevels.command.level.others` | someone's level, also when they are offline |
| `/level top ...` | `royallevels.command.top` | leaderboards |
| `/royallevels give <player> <xp>` | `royallevels.command.give` | bonus level XP (offline too) |
| `/royallevels set <player> <level>` | `royallevels.command.set` | set the level (offline too) |
| `/royallevels settrack <player> <track> <value>` | `royallevels.command.settrack` | repair a track value |
| `/royallevels givetrack <player> <track> [amount]` | `royallevels.command.givetrack` | add to a counted track (command-only sources) |
| `/royallevels recalc [player\|all] [--lower]` | `royallevels.command.recalc` | read every track again; with `--lower`, also bring levels down to what the XP is worth (after a config mistake; online players only) |
| `/royallevels reset <player>` | `royallevels.command.reset` | start the current profile over (offline too: the one they last played) |
| `/royallevels season start <name>\|end\|info\|list` | `royallevels.command.season` | seasons |
| `/royallevels inspect <player> [track]` | `royallevels.command.inspect` | why a track does not move |
| `/royallevels generate [source\|all]` | `royallevels.command.generate` | write tracks for the other plugins |
| `/royallevels skyblock-removed [confirm]` | `royallevels.command.skyblock-removed` | RoyalSkyblock was removed for good (see [RoyalSkyblock profiles](#royalskyblock-profiles)) |
| `/royallevels hand-back <player>` | `royallevels.command.hand-back` | after that, what a player had on profiles |
| `/royallevels reload` | `royallevels.command.reload` | reload |

## libreforge

- Triggers: `gain_level_xp` (value = XP), `level_up_overall` (value = level), `tier_up_track`
  (text = track id, value = tier)
- Conditions: `has_overall_level`, `below_overall_level`, `has_track_tier`
- Effects: `give_level_xp`, `give_track_progress`, `level_xp_multiplier` (only on `give_level_xp`, never
  on tier XP)

## Placeholders

`%royallevels_level%`, `_level_numeral`, `_current_xp`, `_required_xp`, `_total_xp`, `_bonus_xp`,
`_percent`, `_prefix`, `_rank`, `_max_level`; what to do next `%royallevels_next_<n>%` (a whole line), `_name`, `_tier`,
`_percent`, `_xp`; per track `%royallevels_<track>%` (tier), `_numeral`,
`_value`, `_xp`, `_max_tier`, `_name`; per reward `%royallevels_<reward>%`, `_numeral`, `_name`,
`_description`; boards `%royallevels_top_<n>_name%`, `_top_<n>_level`, `%royallevels_ironman_top_<n>_name%`,
`%royallevels_season_top_<n>_name%`, `%royallevels_season_name%`, `%royallevels_season_rank%`.

## API

`com.mystipixel.royallevels.api.RoyalLevelsApi` (static, JDK types only, so it can be called by reflection):
`getLevel`, `getTotalXp`, `getProfile` (the RoyalSkyblock profile they are about), `getTrackTier`, `giveLevelXp`, and for offline players too `getStoredLevel` and
`getStoredTotalXp`, which answer with a `CompletableFuture`. Events: `PlayerLevelXpGainEvent` (cancellable),
`PlayerLevelUpEvent`, `PlayerTrackTierUpEvent`.

## License

MIT
