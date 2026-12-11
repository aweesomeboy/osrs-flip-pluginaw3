package com.osrsflipfinder.runelite;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class WikiMarketFiltersTest
{
	@Test
	public void appliesMarketFiltersTogether()
	{
		WikiMarketFilters.Criteria criteria = new WikiMarketFilters.Criteria();
		criteria.query = "whip";
		criteria.members = WikiMarketFilters.Members.MEMBERS;
		criteria.minBuyPrice = 100L;
		criteria.maxBuyPrice = 150L;
		criteria.minSellPrice = 120L;
		criteria.maxSellPrice = 160L;
		criteria.minNetProfit = 10L;
		criteria.minNetRoi = 5.0;
		criteria.minVolume5m = 20L;
		criteria.minLimitProfit = 500L;

		WikiPriceClient.WikiItemPrice matching = item(4151, "Abyssal whip", true, 70, 120, 140, 20, 16.6, 1400, 25);
		WikiPriceClient.WikiItemPrice lowVolume = item(5000, "Abyssal whip (ornament)", true, 70, 120, 140, 20, 16.6, 1400, 19);
		WikiPriceClient.WikiItemPrice freeToPlay = item(100, "Whip", false, 70, 120, 140, 20, 16.6, 1400, 25);

		List<WikiPriceClient.WikiItemPrice> results = WikiMarketFilters.filterAndSort(
			Arrays.asList(lowVolume, freeToPlay, matching),
			criteria
		);

		assertEquals(1, results.size());
		assertEquals(4151, results.get(0).id);
	}

	@Test
	public void requiresARealBuyLimitForLimitProfitFilters()
	{
		WikiMarketFilters.Criteria criteria = new WikiMarketFilters.Criteria();
		criteria.positiveOnly = false;
		criteria.minLimitProfit = 1L;

		WikiPriceClient.WikiItemPrice unknownLimit = item(1, "No limit", false, null, 100, 110, 10, 10, 0, 5);
		WikiPriceClient.WikiItemPrice knownLimit = item(2, "Known limit", false, 10, 100, 110, 10, 10, 100, 5);

		List<WikiPriceClient.WikiItemPrice> results = WikiMarketFilters.filterAndSort(
			Arrays.asList(unknownLimit, knownLimit),
			criteria
		);

		assertEquals(1, results.size());
		assertEquals(2, results.get(0).id);
	}

	@Test
	public void sortsAscendingWhenDescendingIsDisabled()
	{
		WikiMarketFilters.Criteria criteria = new WikiMarketFilters.Criteria();
		criteria.positiveOnly = false;
		criteria.descending = false;
		criteria.sortBy = WikiMarketFilters.SortBy.VOLUME;

		List<WikiPriceClient.WikiItemPrice> results = WikiMarketFilters.filterAndSort(
			Arrays.asList(
				item(1, "Higher volume", false, 10, 100, 110, 10, 10, 100, 20),
				item(2, "Lower volume", false, 10, 100, 110, 10, 10, 100, 5)
			),
			criteria
		);

		assertEquals(2, results.get(0).id);
		assertEquals(1, results.get(1).id);
	}

	private static WikiPriceClient.WikiItemPrice item(
		int id,
		String name,
		boolean members,
		Integer buyLimit,
		long buyPrice,
		long sellPrice,
		long netProfit,
		double netRoi,
		long maxNetProfit,
		long volume5m
	)
	{
		return new WikiPriceClient.WikiItemPrice(
			id, name, members, buyLimit, buyPrice, sellPrice, netProfit, netRoi, maxNetProfit, volume5m
		);
	}
}
