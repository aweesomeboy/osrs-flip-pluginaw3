package com.osrsflipfinder.runelite;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class WikiMarketFiltersTest
{
	@Test
	public void appliesPriceProfitRoiVolumeMemberAndLimitFilters()
	{
		long now = 1_000_000_000L;
		WikiMarketFilters.Criteria criteria = new WikiMarketFilters.Criteria();
		criteria.query = "whip";
		criteria.members = WikiMarketFilters.Members.MEMBERS;
		criteria.minBuyPrice = 100L;
		criteria.maxBuyPrice = 150L;
		criteria.minSellPrice = 120L;
		criteria.maxSellPrice = 160L;
		criteria.minNetProfit = 10L;
		criteria.maxNetProfit = 30L;
		criteria.minNetRoi = 5.0;
		criteria.maxNetRoi = 20.0;
		criteria.minVolume = 20L;
		criteria.maxVolume = 30L;
		criteria.minHighPriceVolume = 8L;
		criteria.minLowPriceVolume = 12L;
		criteria.minBuyLimit = 60L;
		criteria.maxBuyLimit = 80L;
		criteria.minLimitProfit = 500L;
		criteria.maxLimitProfit = 1500L;
		criteria.maxCapitalAtLimit = 9000L;
		criteria.maxPriceAgeMinutes = 10L;

		WikiPriceClient.WikiItemPrice matching = item(
			4151, "Abyssal whip", true, 70, now - 2 * 60_000L,
			window(120, 140, 20, 16.6, 8, 12), null, null
		);
		WikiPriceClient.WikiItemPrice lowVolume = item(
			5000, "Abyssal whip (ornament)", true, 70, now - 2 * 60_000L,
			window(120, 140, 20, 16.6, 8, 11), null, null
		);
		WikiPriceClient.WikiItemPrice freeToPlay = item(
			100, "Whip", false, 70, now - 2 * 60_000L,
			window(120, 140, 20, 16.6, 8, 12), null, null
		);

		List<WikiPriceClient.WikiItemPrice> results = WikiMarketFilters.filterAndSort(
			Arrays.asList(lowVolume, freeToPlay, matching),
			criteria,
			now
		);

		assertEquals(1, results.size());
		assertEquals(4151, results.get(0).id);
	}

	@Test
	public void filtersAndSortsUsingSelectedHourlyWindow()
	{
		long now = 1_000_000_000L;
		WikiMarketFilters.Criteria criteria = new WikiMarketFilters.Criteria();
		criteria.timeframe = WikiPriceClient.Timeframe.ONE_HOUR;
		criteria.sortBy = WikiMarketFilters.SortBy.VOLUME;
		criteria.descending = false;
		criteria.minVolume = 50L;
		criteria.positiveOnly = false;

		WikiPriceClient.WikiItemPrice highVolume = item(
			1, "High volume", false, 10, now,
			window(100, 110, 10, 10, 5, 5),
			window(100, 110, 10, 10, 40, 40),
			null
		);
		WikiPriceClient.WikiItemPrice lowerVolume = item(
			2, "Lower volume", false, 10, now,
			window(100, 110, 10, 10, 5, 5),
			window(100, 110, 10, 10, 25, 30),
			null
		);
		WikiPriceClient.WikiItemPrice noHourlyData = item(
			3, "No hourly data", false, 10, now,
			window(100, 110, 10, 10, 100, 100),
			null,
			null
		);

		List<WikiPriceClient.WikiItemPrice> results = WikiMarketFilters.filterAndSort(
			Arrays.asList(highVolume, noHourlyData, lowerVolume),
			criteria,
			now
		);

		assertEquals(2, results.size());
		assertEquals(2, results.get(0).id);
		assertEquals(1, results.get(1).id);
	}

	@Test
	public void limitProfitAndCapitalFiltersRequireKnownAffordableLimit()
	{
		WikiMarketFilters.Criteria criteria = new WikiMarketFilters.Criteria();
		criteria.positiveOnly = false;
		criteria.minLimitProfit = 1L;
		criteria.maxCapitalAtLimit = 1_000L;

		WikiPriceClient.WikiItemPrice unknownLimit = item(
			1, "No limit", false, null, 0,
			window(100, 110, 10, 10, 2, 3), null, null
		);
		WikiPriceClient.WikiItemPrice affordable = item(
			2, "Affordable", false, 10, 0,
			window(100, 110, 10, 10, 2, 3), null, null
		);
		WikiPriceClient.WikiItemPrice tooExpensive = item(
			3, "Too expensive", false, 20, 0,
			window(100, 110, 10, 10, 2, 3), null, null
		);

		List<WikiPriceClient.WikiItemPrice> results = WikiMarketFilters.filterAndSort(
			Arrays.asList(unknownLimit, tooExpensive, affordable),
			criteria,
			0
		);

		assertEquals(1, results.size());
		assertEquals(2, results.get(0).id);
	}

	@Test
	public void maximumPriceAgeExcludesStaleAndUnknownPrices()
	{
		long now = 1_000_000_000L;
		WikiMarketFilters.Criteria criteria = new WikiMarketFilters.Criteria();
		criteria.positiveOnly = false;
		criteria.maxPriceAgeMinutes = 10L;

		List<WikiPriceClient.WikiItemPrice> results = WikiMarketFilters.filterAndSort(
			Arrays.asList(
				item(1, "Fresh", false, 10, now - 5 * 60_000L, window(100, 110, 10, 10, 2, 3), null, null),
				item(2, "Stale", false, 10, now - 11 * 60_000L, window(100, 110, 10, 10, 2, 3), null, null),
				item(3, "Unknown age", false, 10, 0, window(100, 110, 10, 10, 2, 3), null, null)
			),
			criteria,
			now
		);

		assertEquals(1, results.size());
		assertEquals(1, results.get(0).id);
	}

	@Test
	public void allowsLossFiltersWhenUnprofitableItemsAreEnabled()
	{
		WikiMarketFilters.Criteria criteria = new WikiMarketFilters.Criteria();
		criteria.positiveOnly = false;
		criteria.minNetProfit = -100L;
		criteria.maxNetProfit = -10L;
		criteria.minNetRoi = -50.0;
		criteria.maxNetRoi = -1.0;

		List<WikiPriceClient.WikiItemPrice> results = WikiMarketFilters.filterAndSort(
			Arrays.asList(
				item(1, "Loss", false, 10, 0, window(100, 80, -20, -20, 2, 3), null, null),
				item(2, "Profit", false, 10, 0, window(100, 120, 20, 20, 2, 3), null, null)
			),
			criteria,
			0
		);

		assertEquals(1, results.size());
		assertEquals(1, results.get(0).id);
	}

	@Test
	public void sortsNewestPricesFirst()
	{
		long now = 1_000_000_000L;
		WikiMarketFilters.Criteria criteria = new WikiMarketFilters.Criteria();
		criteria.sortBy = WikiMarketFilters.SortBy.PRICE_AGE;
		criteria.positiveOnly = false;

		List<WikiPriceClient.WikiItemPrice> results = WikiMarketFilters.filterAndSort(
			Arrays.asList(
				item(1, "Older", false, 10, now - 60 * 60_000L, window(100, 110, 10, 10, 1, 1), null, null),
				item(2, "Fresh", false, 10, now - 60_000L, window(100, 110, 10, 10, 1, 1), null, null),
				item(3, "Unknown", false, 10, 0, window(100, 110, 10, 10, 1, 1), null, null)
			),
			criteria,
			now
		);

		assertEquals(2, results.get(0).id);
		assertEquals(1, results.get(1).id);
		assertEquals(3, results.get(2).id);
	}

	private static WikiPriceClient.PriceWindow window(
		long buyPrice,
		long sellPrice,
		long netProfit,
		double netRoi,
		long highPriceVolume,
		long lowPriceVolume
	)
	{
		return new WikiPriceClient.PriceWindow(
			buyPrice, sellPrice, netProfit, netRoi, highPriceVolume, lowPriceVolume
		);
	}

	private static WikiPriceClient.WikiItemPrice item(
		int id,
		String name,
		boolean members,
		Integer buyLimit,
		long priceUpdatedAtMs,
		WikiPriceClient.PriceWindow fiveMinutes,
		WikiPriceClient.PriceWindow oneHour,
		WikiPriceClient.PriceWindow twentyFourHours
	)
	{
		return new WikiPriceClient.WikiItemPrice(
			id, name, members, buyLimit, priceUpdatedAtMs, fiveMinutes, oneHour, twentyFourHours
		);
	}
}
