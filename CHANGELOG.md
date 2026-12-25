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

