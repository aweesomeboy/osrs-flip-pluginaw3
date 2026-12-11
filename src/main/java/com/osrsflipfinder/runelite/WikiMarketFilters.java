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
		LIMIT_PROFIT,
		BUY_PRICE,
		SELL_PRICE,
		CAPITAL,
		PRICE_AGE
	}

	static final class Criteria
	{
		String query = "";
		Members members = Members.ALL;
		WikiPriceClient.Timeframe timeframe = WikiPriceClient.Timeframe.FIVE_MINUTES;
		SortBy sortBy = SortBy.NET_PROFIT;
		boolean descending = true;
		boolean positiveOnly = true;
		boolean knownBuyLimitOnly;
		Long minBuyPrice;
		Long maxBuyPrice;
		Long minSellPrice;
		Long maxSellPrice;
		Long minNetProfit;
		Long maxNetProfit;
		Double minNetRoi;
		Double maxNetRoi;
		Long minVolume;
		Long maxVolume;
		Long minHighPriceVolume;
		Long minLowPriceVolume;
		Long minBuyLimit;
		Long maxBuyLimit;
		Long minLimitProfit;
		Long maxLimitProfit;
		Long maxCapitalAtLimit;
		Long maxPriceAgeMinutes;
	}

	private WikiMarketFilters()
	{
	}

	static List<WikiPriceClient.WikiItemPrice> filterAndSort(
		List<WikiPriceClient.WikiItemPrice> items,
		Criteria criteria,
		long nowMs
	)
	{
		String query = criteria.query.trim().toLowerCase(Locale.ROOT);
		List<WikiPriceClient.WikiItemPrice> filtered = new ArrayList<>();
		for (WikiPriceClient.WikiItemPrice item : items)
		{
			WikiPriceClient.PriceWindow window = item.window(criteria.timeframe);
			if (window != null && matches(item, window, query, criteria, nowMs))
			{
				filtered.add(item);
			}
		}

		Comparator<WikiPriceClient.WikiItemPrice> comparator;
		switch (criteria.sortBy)
		{
			case ROI:
				comparator = Comparator.comparingDouble(item -> item.window(criteria.timeframe).netRoi);
				break;
			case VOLUME:
				comparator = Comparator.comparingLong(item -> item.window(criteria.timeframe).volume());
				break;
			case LIMIT_PROFIT:
				comparator = Comparator.comparingLong(item ->
					item.window(criteria.timeframe).profitAtLimit(item.buyLimit));
				break;
			case BUY_PRICE:
				comparator = Comparator.comparingLong(item -> item.window(criteria.timeframe).buyPrice);
				break;
			case SELL_PRICE:
				comparator = Comparator.comparingLong(item -> item.window(criteria.timeframe).sellPrice);
				break;
			case CAPITAL:
				comparator = Comparator.comparingLong(item ->
					item.window(criteria.timeframe).capitalAtLimit(item.buyLimit));
				break;
			case PRICE_AGE:
				comparator = Comparator.comparingLong(item -> item.priceUpdatedAtMs);
				break;
			case NET_PROFIT:
			default:
				comparator = Comparator.comparingLong(item -> item.window(criteria.timeframe).netProfit);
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
		WikiPriceClient.PriceWindow window,
		String query,
		Criteria criteria,
		long nowMs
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
		if (criteria.positiveOnly && window.netProfit <= 0
			|| criteria.knownBuyLimitOnly && (item.buyLimit == null || item.buyLimit <= 0))
		{
			return false;
		}
		if (!withinRange(window.buyPrice, criteria.minBuyPrice, criteria.maxBuyPrice)
			|| !withinRange(window.sellPrice, criteria.minSellPrice, criteria.maxSellPrice)
			|| !withinRange(window.netProfit, criteria.minNetProfit, criteria.maxNetProfit)
			|| !withinRange(window.netRoi, criteria.minNetRoi, criteria.maxNetRoi)
			|| !withinRange(window.volume(), criteria.minVolume, criteria.maxVolume)
			|| criteria.minHighPriceVolume != null && window.highPriceVolume < criteria.minHighPriceVolume
			|| criteria.minLowPriceVolume != null && window.lowPriceVolume < criteria.minLowPriceVolume
			|| criteria.minBuyLimit != null && !atLeast(item.buyLimit, criteria.minBuyLimit)
			|| criteria.maxBuyLimit != null && !atMost(item.buyLimit, criteria.maxBuyLimit)
			|| (criteria.minLimitProfit != null || criteria.maxLimitProfit != null
				|| criteria.maxCapitalAtLimit != null)
				&& (item.buyLimit == null || item.buyLimit <= 0)
			|| criteria.minLimitProfit != null
				&& window.profitAtLimit(item.buyLimit) < criteria.minLimitProfit
			|| criteria.maxLimitProfit != null
				&& window.profitAtLimit(item.buyLimit) > criteria.maxLimitProfit
			|| criteria.maxCapitalAtLimit != null
				&& window.capitalAtLimit(item.buyLimit) > criteria.maxCapitalAtLimit
			|| criteria.maxPriceAgeMinutes != null && isTooOld(item, criteria.maxPriceAgeMinutes, nowMs))
		{
			return false;
		}
		return true;
	}

	private static boolean withinRange(long value, Long minimum, Long maximum)
	{
		return (minimum == null || value >= minimum) && (maximum == null || value <= maximum);
	}

	private static boolean withinRange(double value, Double minimum, Double maximum)
	{
		return (minimum == null || value >= minimum) && (maximum == null || value <= maximum);
	}

	private static boolean atLeast(Integer value, long minimum)
	{
		return value != null && value >= minimum;
	}

	private static boolean atMost(Integer value, long maximum)
	{
		return value != null && value <= maximum;
	}

	private static boolean isTooOld(
		WikiPriceClient.WikiItemPrice item,
		long maxAgeMinutes,
		long nowMs
	)
	{
		if (item.priceUpdatedAtMs <= 0)
		{
			return true;
		}
		long ageMs = Math.max(0L, nowMs - item.priceUpdatedAtMs);
		long maxAgeMs = maxAgeMinutes > Long.MAX_VALUE / 60_000L
			? Long.MAX_VALUE
			: maxAgeMinutes * 60_000L;
		return ageMs > maxAgeMs;
	}
}
