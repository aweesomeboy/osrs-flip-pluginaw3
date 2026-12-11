package com.osrsflipfinder.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import javax.inject.Singleton;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Reads the public Old School RuneScape prices API and calculates local margins. */
@Singleton
public class WikiPriceClient
{
	static final String API_BASE_URL = "https://prices.runescape.wiki/api/v1/osrs";
	private static final String USER_AGENT =
		"osrs-flip-plugin/2.0.4 (RuneLite plugin; https://github.com/aweesomeboy/osrs-flip-pluginaw3)";
	private static final long MAPPING_TTL_MS = 24L * 60L * 60L * 1000L;
	private final OkHttpClient httpClient;
	private final Gson gson;
	private final String apiBaseUrl;
	private volatile List<MappingItem> mapping;
	private volatile long mappingFetchedAtMs;
	private volatile Map<Integer, WikiItemPrice> latestPrices = Collections.emptyMap();

	@Inject
	WikiPriceClient(OkHttpClient httpClient, Gson gson)
	{
		this(httpClient, gson, API_BASE_URL);
	}

	WikiPriceClient(OkHttpClient httpClient, Gson gson, String apiBaseUrl)
	{
		this.httpClient = httpClient;
		this.gson = gson;
		this.apiBaseUrl = apiBaseUrl;
	}

	MarketSnapshot fetchMarket() throws IOException
	{
		long now = System.currentTimeMillis();
		List<MappingItem> items = getMapping(now);
		LatestResponse latest = get("/latest", LatestResponse.class);
		FiveMinuteResponse fiveMinute = get("/5m", FiveMinuteResponse.class);
		List<String> warnings = new ArrayList<>();
		FiveMinuteResponse oneHour = getOptionalWindow("/1h", warnings);
		FiveMinuteResponse twentyFourHours = getOptionalWindow("/24h", warnings);
		if (latest == null || latest.data == null)
		{
			throw new IOException("The Wiki price API returned no latest prices");
		}

		List<WikiItemPrice> prices = new ArrayList<>();
		long updatedAtMs = fiveMinute != null && fiveMinute.timestamp > 0
			? fiveMinute.timestamp * 1000L
			: now;
		for (MappingItem item : items)
		{
			if (item == null || item.id <= 0 || item.name == null || item.name.isBlank())
			{
				continue;
			}
			LatestPrice current = latest.data.get(String.valueOf(item.id));
			if (current == null)
			{
				continue;
			}
			FiveMinutePrice recent = fiveMinute != null && fiveMinute.data != null
				? fiveMinute.data.get(String.valueOf(item.id))
				: null;
			FiveMinutePrice hourly = oneHour != null && oneHour.data != null
				? oneHour.data.get(String.valueOf(item.id))
				: null;
			FiveMinutePrice daily = twentyFourHours != null && twentyFourHours.data != null
				? twentyFourHours.data.get(String.valueOf(item.id))
				: null;
			PriceWindow fiveMinuteWindow = createWindow(recent, current, item.id, true);
			if (fiveMinuteWindow == null)
			{
				continue;
			}

			long lastSeen = Math.max(nonNegative(current.highTime), nonNegative(current.lowTime)) * 1000L;
			if (lastSeen > updatedAtMs)
			{
				updatedAtMs = lastSeen;
			}
			long priceUpdatedAtMs = oldestPriceTimestamp(current);
			prices.add(new WikiItemPrice(
				item.id,
				item.name,
				item.members,
				item.limit,
				priceUpdatedAtMs,
				fiveMinuteWindow,
				createWindow(hourly, null, item.id, false),
				createWindow(daily, null, item.id, false)
			));
		}
		Map<Integer, WikiItemPrice> byId = new HashMap<>(prices.size());
		for (WikiItemPrice price : prices)
		{
			byId.put(price.id, price);
		}
		latestPrices = Collections.unmodifiableMap(byId);
		return new MarketSnapshot(prices, updatedAtMs, warnings);
	}

	WikiItemPrice cachedPrice(int itemId)
	{
		return latestPrices.get(itemId);
	}

	private FiveMinuteResponse getOptionalWindow(String path, List<String> warnings)
	{
		try
		{
			return get(path, FiveMinuteResponse.class);
		}
		catch (IOException ex)
		{
			warnings.add(path + ": " + ex.getMessage());
			return null;
		}
	}

	private PriceWindow createWindow(FiveMinutePrice period, LatestPrice fallback, int itemId, boolean allowFallback)
	{
		Long buy = period != null ? period.avgLowPrice : null;
		Long sell = period != null ? period.avgHighPrice : null;
		if (allowFallback && fallback != null)
		{
			buy = positiveOrFallback(buy, fallback.low);
			sell = positiveOrFallback(sell, fallback.high);
		}
		if (buy == null || buy <= 0 || sell == null || sell <= 0)
		{
			return null;
		}

		long highVolume = period == null ? 0 : nonNegative(period.highPriceVolume);
		long lowVolume = period == null ? 0 : nonNegative(period.lowPriceVolume);
		long netProfit = sell - buy - GeTax.geTaxPerItem(sell, itemId);
		return new PriceWindow(
			buy,
			sell,
			netProfit,
			100.0 * netProfit / buy,
			highVolume,
			lowVolume
		);
	}

	private static long oldestPriceTimestamp(LatestPrice price)
	{
		long high = nonNegative(price.highTime);
		long low = nonNegative(price.lowTime);
		return high > 0 && low > 0 ? Math.min(high, low) * 1000L : 0L;
	}

	private List<MappingItem> getMapping(long now) throws IOException
	{
		List<MappingItem> cached = mapping;
		if (cached != null && now - mappingFetchedAtMs < MAPPING_TTL_MS)
		{
			return cached;
		}
		synchronized (this)
		{
			if (mapping != null && now - mappingFetchedAtMs < MAPPING_TTL_MS)
			{
				return mapping;
			}
			JsonArray response = get("/mapping", JsonArray.class);
			if (response == null || response.size() == 0)
			{
				throw new IOException("The Wiki price API returned no item mapping");
			}
			List<MappingItem> items = new ArrayList<>(response.size());
			try
			{
				for (JsonElement element : response)
				{
					items.add(gson.fromJson(element, MappingItem.class));
				}
			}
			catch (JsonParseException ex)
			{
				throw new IOException("Invalid item mapping from the Wiki price API", ex);
			}
			mapping = items;
			mappingFetchedAtMs = now;
			return mapping;
		}
	}

	private <T> T get(String path, Class<T> type) throws IOException
	{
		Request request = new Request.Builder()
			.url(apiBaseUrl + path)
			.header("User-Agent", USER_AGENT)
			.get()
			.build();
		try (Response response = httpClient.newCall(request).execute())
		{
			ResponseBody body = response.body();
			String raw = body != null ? body.string() : "";
			if (!response.isSuccessful())
			{
				throw new IOException("Wiki price API request failed (" + response.code() + ")");
			}
			try
			{
				return gson.fromJson(raw, type);
			}
			catch (JsonParseException ex)
			{
				throw new IOException("Invalid response from the Wiki price API at " + path, ex);
			}
		}
	}

	private static long positiveOrFallback(Long primary, Long fallback)
	{
		if (primary != null && primary > 0)
		{
			return primary;
		}
		return fallback != null && fallback > 0 ? fallback : 0L;
	}

	private static long nonNegative(Long value)
	{
		return value == null ? 0L : Math.max(0, value);
	}

	static final class MarketSnapshot
	{
		final List<WikiItemPrice> items;
		final long updatedAtMs;
		final List<String> warnings;

		MarketSnapshot(List<WikiItemPrice> items, long updatedAtMs, List<String> warnings)
		{
			this.items = items;
			this.updatedAtMs = updatedAtMs;
			this.warnings = warnings;
		}
	}

	enum Timeframe
	{
		FIVE_MINUTES("5m average"),
		ONE_HOUR("1h average"),
		TWENTY_FOUR_HOURS("24h average");

		private final String label;

		Timeframe(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	static final class PriceWindow
	{
		final long buyPrice;
		final long sellPrice;
		final long netProfit;
		final double netRoi;
		final long highPriceVolume;
		final long lowPriceVolume;

		PriceWindow(
			long buyPrice,
			long sellPrice,
			long netProfit,
			double netRoi,
			long highPriceVolume,
			long lowPriceVolume
		)
		{
			this.buyPrice = buyPrice;
			this.sellPrice = sellPrice;
			this.netProfit = netProfit;
			this.netRoi = netRoi;
			this.highPriceVolume = highPriceVolume;
			this.lowPriceVolume = lowPriceVolume;
		}

		long volume()
		{
			return highPriceVolume + lowPriceVolume;
		}

		long profitAtLimit(Integer buyLimit)
		{
			return buyLimit != null && buyLimit > 0 ? multiplySaturated(netProfit, buyLimit) : 0L;
		}

		long capitalAtLimit(Integer buyLimit)
		{
			return buyLimit != null && buyLimit > 0 ? multiplySaturated(buyPrice, buyLimit) : 0L;
		}

		private static long multiplySaturated(long value, int multiplier)
		{
			if (value > 0 && value > Long.MAX_VALUE / multiplier)
			{
				return Long.MAX_VALUE;
			}
			if (value < 0 && value < Long.MIN_VALUE / multiplier)
			{
				return Long.MIN_VALUE;
			}
			return value * multiplier;
		}
	}

	static final class WikiItemPrice
	{
		final int id;
		final String name;
		final boolean members;
		final Integer buyLimit;
		final long priceUpdatedAtMs;
		final PriceWindow fiveMinutes;
		final PriceWindow oneHour;
		final PriceWindow twentyFourHours;

		WikiItemPrice(
			int id,
			String name,
			boolean members,
			Integer buyLimit,
			long priceUpdatedAtMs,
			PriceWindow fiveMinutes,
			PriceWindow oneHour,
			PriceWindow twentyFourHours
		)
		{
			this.id = id;
			this.name = name;
			this.members = members;
			this.buyLimit = buyLimit;
			this.priceUpdatedAtMs = priceUpdatedAtMs;
			this.fiveMinutes = fiveMinutes;
			this.oneHour = oneHour;
			this.twentyFourHours = twentyFourHours;
		}

		PriceWindow window(Timeframe timeframe)
		{
			switch (timeframe)
			{
				case ONE_HOUR:
					return oneHour;
				case TWENTY_FOUR_HOURS:
					return twentyFourHours;
				case FIVE_MINUTES:
				default:
					return fiveMinutes;
			}
		}
	}

	private static final class MappingItem
	{
		private int id;
		private String name;
		private boolean members;
		private Integer limit;
	}

	private static final class LatestResponse
	{
		private Map<String, LatestPrice> data = new HashMap<>();
	}

	private static final class LatestPrice
	{
		private Long high;
		private Long highTime;
		private Long low;
		private Long lowTime;
	}

	private static final class FiveMinuteResponse
	{
		private long timestamp;
		private Map<String, FiveMinutePrice> data = new HashMap<>();
	}

	private static final class FiveMinutePrice
	{
		private Long avgHighPrice;
		private Long highPriceVolume;
		private Long avgLowPrice;
		private Long lowPriceVolume;
	}
}
