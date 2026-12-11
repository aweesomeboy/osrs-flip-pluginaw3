# OSRS Flips — RuneLite Plugin

A standalone RuneLite market browser that reads live Old School RuneScape prices from the [OSRS Wiki prices API](https://prices.runescape.wiki/). It compares the Wiki's 5-minute average low/high prices, estimates Grand Exchange tax, and ranks positive after-tax margins locally. No account, pairing, API key, or separate web service is needed.

**Price margins are estimates, not guaranteed fills.** This plugin does not automate or place trades.

## Features

- Search by item name or ID, and filter by member status.
- Set minimum and maximum buy/sell prices, minimum after-tax profit per item, ROI, 5-minute volume, or estimated profit at the item's Wiki buy limit.
- Include unprofitable margins or restrict results to items with a known buy limit.
- Sort ascending or descending by net profit per item, ROI, 5-minute volume, or estimated profit at the buy limit.
- Choose automatic refresh every 1, 5, or 15 minutes, or refresh manually; item mappings are cached for 24 hours.
- Reset filters at any time. All calculations and filters run locally.

The plugin requests `/mapping`, `/latest`, and `/5m` from `https://prices.runescape.wiki/api/v1/osrs`, and sends a descriptive User-Agent as required by the Wiki API. Market data is not sent to another service.

## Build

Requirements: Java 11+ and the included Gradle wrapper.

```bash
./gradlew build
./gradlew shadowJar
```

Output JAR: `build/libs/osrs-flip-plugin-2.0.3-all.jar`

Run the embedded client during development:

```bash
./gradlew run
```

To sideload into RuneLite with Developer Mode enabled:

```bash
./gradlew installSideloaded
```

## Price interpretation

The plugin uses the Wiki's 5-minute average low price as the estimated buy price and average high price as the estimated sell price. If a 5-minute average is unavailable, it falls back to the corresponding latest price. Estimated net profit deducts the current GE tax calculation. Buy-limit profit is only calculated when the Wiki mapping includes a positive buy limit. These are historical market observations, not live order-book quotes, and actual fills can differ.

## Privacy

Only public market-price requests are made to the OSRS Wiki API. The plugin does not upload Grand Exchange activity, account identifiers, or inventory data.
