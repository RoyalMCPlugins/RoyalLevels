# RoyalLevels

One overall level for each player, earned from milestones across the whole server. Built on eco and libreforge.

- Tracks for skills, collections, jobs, pets, placeholders or libreforge triggers
- Level rewards made of libreforge effects
- `/royallevels generate` writes tracks for the plugins you have
- Leaderboards and seasons
- A level for each profile with RoyalSkyblock

## Requirements

Paper 26.2 or newer on Java 25, and eco (libreforge is bundled). Optional: PlaceholderAPI, the Eco plugins and RoyalSkyblock.

## Documentation

[Setup, commands and configuration](https://royalmcplugins.github.io/plugins/royallevels/)

For developers: [API and events](https://royalmcplugins.github.io/plugins/royallevels/#for-developers)

## Download

[GitHub releases](https://github.com/RoyalMCPlugins/RoyalLevels/releases)

## Building

Needs JDK 25. The jar for your server is the one in `bin/`.

```bash
./gradlew build
```

After an Auxilor update that moves libreforge, set `libreforge-version` in `gradle.properties` to the version in the server's `plugins/libreforge/versions/`, build, and check the jar:

```bash
tools/libreforge-abi-check.sh build/libs/RoyalLevels.jar <libreforge jar> <eco jar>
```

## License

[MIT](LICENSE)
