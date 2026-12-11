# OSRS Flips — RuneLite Plugin

A RuneLite market browser that compares live Old School RuneScape prices from the [OSRS Wiki prices API](https://prices.runescape.wiki/) and provides an optional flip-suggestions view backed by GP Pilot. The Wiki browser needs no account, pairing, or API key.

**Price margins are estimates, not guaranteed fills.** This plugin does not automate or place trades.

## Features

- Search by item name or ID, and filter by member status.
- Compare 5-minute, 1-hour, and 24-hour average prices; missing historical windows are excluded rather than filled with guessed values.
- Set minimum/maximum buy and sell prices, after-tax profit, ROI, and volume, plus high/low-side volume, buy-limit range, profit-at-limit, capital-at-limit, and maximum price-age filters.
- Include unprofitable margins or restrict results to items with a known buy limit.
- Sort ascending or descending by net profit, ROI, volume, buy price, sell price, capital required, price freshness, or estimated profit at the buy limit.
- Choose automatic refresh every 1, 5, or 15 minutes, or refresh manually; item mappings are cached for 24 hours.
- Click an item to open its OSRS Wiki page. Reset filters at any time; all calculations and filters run locally.
- Open **Flip Suggestions** for Flips, High Alch, or Market Flux results. Search, budget, membership, and results stay in the main view; profitability, volume/ROI/profit presets, tab-specific options, sorting, and advanced ranges are grouped in the collapsed **Filters** section. Filters are persisted separately per tab; edits refresh after a 400 ms debounce, with requests limited to once per minute.
- Click a suggestion to expand its item details, including available IDs, membership, margins/tax, per-limit or budgeted profit, confidence, and momentum.
- Active filters appear as removable chips, with a reset count and the API's total-result count. The panel only sends parameters supported by the selected tab and shows the server's error text for HTTP 400 responses.
- Suggestions use `GET /api/public/flips`, `/api/public/alch`, or `/api/public/flux` on `gppilot.lovable.app`. The selected endpoint receives your IP address and the active query filters.

The Wiki browser requests `/mapping`, `/latest`, `/5m`, `/1h`, and `/24h` from `https://prices.runescape.wiki/api/v1/osrs`, and sends a descriptive User-Agent as required by the Wiki API. `/1h` and `/24h` are optional: if either is unavailable, live 5-minute prices still load and that window is marked unavailable. Wiki price data remains local; the separate suggestions view sends its configured filters to the GP Pilot endpoint described above.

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

The selected window's average low price is used as the estimated buy price and average high price as the estimated sell price. For the 5-minute window only, a missing average falls back to the corresponding latest price; missing 1-hour or 24-hour averages stay unavailable. Estimated net profit deducts the current GE tax calculation. Buy-limit profit and required capital are only calculated when the Wiki mapping includes a positive buy limit. Price age uses the older of the latest high/low observations, so the stale-price filter won't treat one recent side as a fully fresh quote. These are historical market observations, not live order-book quotes, and actual fills can differ.

## Privacy

The Wiki browser requests public price data from the OSRS Wiki. The suggestions view sends its configured filters and search text to GP Pilot. It does not send account identifiers, inventory data, or Grand Exchange activity.
