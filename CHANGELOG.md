## 2026.52.4 - 2026-12-27

### Before you update
- Back up `plugins/RoyalLevels/config.yml`. Settings that an older version already removed from it don't come back by themselves, so add them again after the update.
- If your config has both `xp-requirements` and `xp-formula`, the list is used now.

### Fixes
- Settings you add to `config.yml` stay there. Before, `max-level`, `xp-requirements` and your own entries under `prefixes`, `reward-messages` or `placeholders` were removed at every start.
- `xp-requirements` works: when it is set it is used instead of the formula, and the highest level is the length of the list, or `max-level` if that is lower.

## 2026.52.3 - 2026-12-26

### Before you update
- Back up `plugins/RoyalLevels/` (or your MySQL database) and eco's player data first. No database tables are added or changed. Without RoyalSkyblock you can go back to 2026.52.2. With RoyalSkyblock, restore the backup to go back.
- Servers that share one database have to be stopped and updated together.
- **Without RoyalSkyblock nothing changes:** every player has one level.
- **With RoyalSkyblock:** it has to be 2026.52.2 or newer, otherwise levels stay closed. We recommend 2026.52.4. Every profile keeps the level it has, Ironman ones too.
- **Adding RoyalSkyblock to a running server?** Use 2026.52.4 from the start. It moves a player's level to their first profile when they first log in. Their place on the leaderboard, their season progress and waiting staff changes go along. If eco's data is in a shared database, set `profiles.take-over-eco-data: true` in RoyalSkyblock's `config.yml` before players join. Otherwise everyone starts at zero.
- A level that was not moved can be moved later by staff with `/is admin ecodata <player>`.
- New settings and messages are added to your files by themselves.
- **If RoyalSkyblock is missing:** on a server that used it, levels are closed while RoyalSkyblock is missing, switched off or too old. Nothing is lost, and the console says what is wrong. Put it back and everything is there again.
- **Removed RoyalSkyblock for good,** now or earlier, and levels are closed? Run `/royallevels skyblock-removed confirm` and restart. This counts for all Royal plugins on that server. **Only confirm when no server on that database runs RoyalSkyblock any more.**
- After that, every player has one level again and doesn't get the levels of their profiles. `/royallevels hand-back <player>` shows the best level they had on a profile, so you can give it back with `/royallevels set`. It also frees season rewards that were still waiting on a profile.

### Features
- `/royallevels generate contests` now also works on a server with RoyalSkyblock. It needs RoyalContests 2026.52.2.
- New permissions for the two staff commands, for operators by default: `royallevels.command.skyblock-removed` and `royallevels.command.hand-back`.
- For developers: `getProfile` in the API tells which profile a player's level belongs to.

### Fixes
- The compass in the main menu only says that every track is complete when that is true. Otherwise it shows the new text `gui.next-steps.none-now`.
- The console line about tracks whose plugin is not installed comes once per start.
- Leaderboards, season progress and season rewards are handled more safely when a profile is deleted, a player leaves a coop or the database can't be reached.

## 2026.52.2 - 2026-12-25

### Before you update
- Back up `plugins/RoyalLevels/` (or your MySQL database) and eco's player data first. The database gets two new tables. Going back to 2026.52.1 works.
- **The main menu gets a compass at row 5, column 5,** also on existing servers. If another button is already there, that button stays and the compass is not shown. `gui.next-steps.enabled: false` in `config.yml` turns it off.
- The Farming and Mining tracks each give 750 level XP in total on new installs, like the generated skill tracks. Your own track files are not changed and still give 250 each. To change them, set `tier-xp: "5 * ceil(%tier% / 10)"` in `tracks/skills/farming.yml` and `mining.yml`.
- New settings are added to your `config.yml` by themselves.

### Features
- The compass lists the tracks a player is closest to a new tier on. `%royallevels_next_1%` to `%royallevels_next_10%` show the same lines elsewhere, also with `_name`, `_tier`, `_percent` and `_xp`.
- For tracks of other plugins, the new optional `value-progress` in a track file names a placeholder that shows how close the next level is.
- `/level <player>` and `/royallevels give`, `set` and `reset` work for offline players. They use the profile the player last played, and the change is carried out when the player next plays it.
- `/royallevels generate garden` and `generate garden-milestones` write tracks for Garden level, visitors served and crop milestones. They need RoyalGarden 2026.52.0 or newer and PlaceholderAPI.
- RoyalBazaar 2026.52.3 can ask for a minimum level (`trading.min-level`), and RoyalAuctions 2026.52.2 can allow more listings at higher levels (`listings.max-per-level`). Both are off by default.
- For developers: `getStoredLevel` and `getStoredTotalXp` also answer for offline players.

### Fixes
- XP earned between seasons does not count toward the next season, also after a crash.
- A track whose plugin is not installed no longer logs errors. One line in the log names these tracks.

### Not tested
- Changes for offline players with several servers on one MySQL database.

## 2026.52.1 - 2026-12-24

### Before you update
- Back up `plugins/RoyalLevels/` and eco's player data first.
- **Check `storage` in `config.yml`.** The previous version ignored it and always used `levels.db`. If yours is set to MySQL, this version really uses MySQL, and the boards and seasons in `levels.db` are not copied over.
- A `config.yml` with a YAML error now stops the plugin at startup. The console names the line.
- `every: 5` under `level-up-effects` now always means levels 5, 10, 15 and so on. Before, it depended on when the server last restarted.
- On MySQL 8 with a password user, add `allowPublicKeyRetrieval=true` to `storage.mysql.properties`.

### Features
- `/royallevels generate` writes ready-made tracks for your Eco and Royal plugins. It only adds files.
- Season rewards, a season calendar, and `/level top season <name>` for past seasons.
- `/royallevels inspect` shows why a track does not move.
- `/royallevels recalc --lower` brings levels down after a config mistake.

### Fixes
- Profiles stay safe when the database is down at startup.
- Coin rewards go by the level reached.
- Rewards, seasons and menus stay right after a reload, a profile switch and admin changes.
- A coop member who left no longer ranks with the coop (RoyalSkyblock 2026.52.1).

## 2026.52.0 - 2026-12-23

### Features
- /royallevels givetrack and command-only counted tracks (`4668bb4`)
- RoyalLevels overall level plugin (`071c397`)

### Fixes
- a file with broken YAML is skipped on its own, at startup too (`af96419`)
- live test findings (`7781ef4`)
- review findings (paid levels, quiet backfill per track, commit depth, cap) and README (`f14da3f`)

