package com.osrsflipfinder.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.util.ArrayList;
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
		"osrs-flip-plugin/2.0.3 (RuneLite plugin; https://github.com/aweesomeboy/osrs-flip-pluginaw3)";
	private static final long MAPPING_TTL_MS = 24L * 60L * 60L * 1000L;
	private final OkHttpClient httpClient;
	private final Gson gson;
	private final String apiBaseUrl;
	private volatile List<MappingItem> mapping;
	private volatile long mappingFetchedAtMs;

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

			long buy = positiveOrFallback(recent != null ? recent.avgLowPrice : null, current.low);
			long sell = positiveOrFallback(recent != null ? recent.avgHighPrice : null, current.high);
			if (buy <= 0 || sell <= 0)
			{
				continue;
			}

			long volume5m = recent == null ? 0
				: nonNegative(recent.highPriceVolume) + nonNegative(recent.lowPriceVolume);
			long tax = GeTax.geTaxPerItem(sell, item.id);
			long net = sell - buy - tax;
			long qty = item.limit != null && item.limit > 0 ? item.limit : 0L;
			long lastSeen = Math.max(nonNegative(current.highTime), nonNegative(current.lowTime)) * 1000L;
			if (lastSeen > updatedAtMs)
			{
				updatedAtMs = lastSeen;
			}
			prices.add(new WikiItemPrice(
				item.id,
				item.name,
				item.members,
				item.limit,
				buy,
				sell,
				net,
				100.0 * net / buy,
				net * qty,
				volume5m
			));
		}
		return new MarketSnapshot(prices, updatedAtMs);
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

		MarketSnapshot(List<WikiItemPrice> items, long updatedAtMs)
		{
			this.items = items;
			this.updatedAtMs = updatedAtMs;
		}
	}

	static final class WikiItemPrice
	{
		final int id;
		final String name;
		final boolean members;
		final Integer buyLimit;
		final long buyPrice;
		final long sellPrice;
		final long netProfit;
		final double netRoi;
		final long maxNetProfit;
		final long volume5m;

		WikiItemPrice(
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
			this.id = id;
			this.name = name;
			this.members = members;
			this.buyLimit = buyLimit;
			this.buyPrice = buyPrice;
			this.sellPrice = sellPrice;
			this.netProfit = netProfit;
			this.netRoi = netRoi;
			this.maxNetProfit = maxNetProfit;
			this.volume5m = volume5m;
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
