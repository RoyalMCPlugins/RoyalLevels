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

