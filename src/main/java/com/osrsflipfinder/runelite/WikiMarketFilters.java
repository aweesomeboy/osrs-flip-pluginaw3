package com.osrsflipfinder.runelite;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Local filtering and sorting for the Wiki-backed market browser. */
final class WikiMarketFilters
{
	enum Members
	{
		ALL,
		MEMBERS,
		FREE
	}

	enum SortBy
	{
		NET_PROFIT,
		ROI,
		VOLUME,
		LIMIT_PROFIT
	}

	static final class Criteria
	{
		String query = "";
		Members members = Members.ALL;
		SortBy sortBy = SortBy.NET_PROFIT;
		boolean descending = true;
		boolean positiveOnly = true;
		boolean knownBuyLimitOnly;
		Long minBuyPrice;
		Long maxBuyPrice;
		Long minSellPrice;
		Long maxSellPrice;
		Long minNetProfit;
		Double minNetRoi;
		Long minVolume5m;
		Long minLimitProfit;
	}

	private WikiMarketFilters()
	{
	}

	static List<WikiPriceClient.WikiItemPrice> filterAndSort(
		List<WikiPriceClient.WikiItemPrice> items,
		Criteria criteria
	)
	{
		String query = criteria.query.trim().toLowerCase(Locale.ROOT);
		List<WikiPriceClient.WikiItemPrice> filtered = new ArrayList<>();
		for (WikiPriceClient.WikiItemPrice item : items)
		{
			if (matches(item, query, criteria))
			{
				filtered.add(item);
			}
		}

		Comparator<WikiPriceClient.WikiItemPrice> comparator;
		switch (criteria.sortBy)
		{
			case ROI:
				comparator = Comparator.comparingDouble(item -> item.netRoi);
				break;
			case VOLUME:
				comparator = Comparator.comparingLong(item -> item.volume5m);
				break;
			case LIMIT_PROFIT:
				comparator = Comparator.comparingLong(item -> item.maxNetProfit);
				break;
			case NET_PROFIT:
			default:
				comparator = Comparator.comparingLong(item -> item.netProfit);
				break;
		}
		comparator = comparator.thenComparing(item -> item.name.toLowerCase(Locale.ROOT));
		if (criteria.descending)
		{
			comparator = comparator.reversed();
		}
		filtered.sort(comparator);
		return filtered;
	}

	private static boolean matches(
		WikiPriceClient.WikiItemPrice item,
		String query,
		Criteria criteria
	)
	{
		if (!query.isEmpty()
			&& !item.name.toLowerCase(Locale.ROOT).contains(query)
			&& !String.valueOf(item.id).contains(query))
		{
			return false;
		}
		if (criteria.members == Members.MEMBERS && !item.members
			|| criteria.members == Members.FREE && item.members)
		{
			return false;
		}
		if (criteria.positiveOnly && item.netProfit <= 0
			|| criteria.knownBuyLimitOnly && (item.buyLimit == null || item.buyLimit <= 0))
		{
			return false;
		}
		if (criteria.minBuyPrice != null && item.buyPrice < criteria.minBuyPrice
			|| criteria.maxBuyPrice != null && item.buyPrice > criteria.maxBuyPrice
			|| criteria.minSellPrice != null && item.sellPrice < criteria.minSellPrice
			|| criteria.maxSellPrice != null && item.sellPrice > criteria.maxSellPrice
			|| criteria.minNetProfit != null && item.netProfit < criteria.minNetProfit
			|| criteria.minNetRoi != null && item.netRoi < criteria.minNetRoi
			|| criteria.minVolume5m != null && item.volume5m < criteria.minVolume5m
			|| criteria.minLimitProfit != null
				&& (item.buyLimit == null || item.buyLimit <= 0 || item.maxNetProfit < criteria.minLimitProfit))
		{
			return false;
		}
		return true;
	}
}
