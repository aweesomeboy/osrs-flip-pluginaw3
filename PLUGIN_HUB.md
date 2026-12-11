# OSRS Flips — RuneLite Plugin Hub

This checklist is for listing OSRS Flips in the [RuneLite Plugin Hub](https://github.com/runelite/plugin-hub).

## Before submission

- The plugin repository must be public and the pinned commit must build.
- `runelite-plugin.properties` and the plugin icon must satisfy the current Plugin Hub requirements.
- Confirm the plugin does not automate or place Grand Exchange offers.
- Disclose that the plugin contacts the OSRS Wiki prices API at `https://prices.runescape.wiki/api/v1/osrs`.
- The plugin sends no account, inventory, or Grand Exchange activity data to the Wiki API or another service.

## Submit

1. Run `./gradlew test shadowJar` and publish the source changes to the public repository.
2. Fork and clone [runelite/plugin-hub](https://github.com/runelite/plugin-hub).
3. Add `plugins/osrs-flips` with the repository URL and the full 40-character commit SHA:

   ```text
   repository=https://github.com/aweesomeboy/osrs-flip-pluginaw3.git
   commit=FULL_40_CHARACTER_COMMIT_SHA
   ```

4. Open a pull request against the Plugin Hub repository and describe the Wiki-powered market browser, its external API requests, and that it does not automate trading.

Use the Plugin Hub's current review checklist and update instructions; its requirements may change.

## Sideload

Until approved, build and install locally with Developer Mode enabled:

```bash
./gradlew installSideloaded
```

The generated JAR is `build/libs/osrs-flip-plugin-2.0.4-all.jar`.
