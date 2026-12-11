package com.osrsflipfinder.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Asynchronous client for GP Pilot's public market endpoints. */
@Singleton
public class FlipSuggestionsClient
{
	static final String API_BASE_URL = "https://gppilot.lovable.app/api/public";
	private static final Set<String> COMMON_PARAMETERS = setOf(
		"cash", "q", "membership", "minVolume", "maxVolume", "sort", "direction", "limit", "offset"
	);

	private final OkHttpClient httpClient;
	private final Gson gson;
	private final String apiBaseUrl;

	@Inject
	FlipSuggestionsClient(OkHttpClient httpClient, Gson gson)
	{
		this(httpClient, gson, API_BASE_URL);
	}

	FlipSuggestionsClient(OkHttpClient httpClient, Gson gson, String apiBaseUrl)
	{
		this.httpClient = httpClient;
		this.gson = gson;
		this.apiBaseUrl = apiBaseUrl;
	}

	Call fetch(Tab tab, Map<String, String> parameters, Callback callback)
	{
		Request request = new Request.Builder()
			.url(buildUrl(tab, parameters))
			.get()
			.header("Accept", "application/json")
			.build();
		Call call = httpClient.newCall(request);
		call.enqueue(new okhttp3.Callback()
		{
			@Override
			public void onFailure(Call call, IOException exception)
			{
				callback.onFailure(exception, 0);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (Response closeableResponse = response)
				{
					int statusCode = response.code();
					ResponseBody body = response.body();
					String raw = body == null ? "" : body.string();
					if (!response.isSuccessful())
					{
						callback.onFailure(new ApiException(statusCode, readError(raw, statusCode)), statusCode);
						return;
					}

					FlipSuggestionsResponse result;
					try
					{
						result = gson.fromJson(raw, FlipSuggestionsResponse.class);
					}
					catch (JsonParseException exception)
					{
						callback.onFailure(new IOException("Invalid suggestions response", exception), statusCode);
						return;
					}
					if (result == null || result.items == null)
					{
						callback.onFailure(new IOException("Suggestions response had no items"), statusCode);
						return;
					}
					callback.onSuccess(result);
				}
				catch (IOException exception)
				{
					callback.onFailure(exception, response.code());
				}
			}
		});
		return call;
	}

	HttpUrl buildUrl(Tab tab, Map<String, String> parameters)
	{
		HttpUrl parsedUrl = HttpUrl.parse(apiBaseUrl);
		if (parsedUrl == null)
		{
			throw new IllegalArgumentException("Invalid flip suggestions API URL");
		}
		Set<String> allowed = new HashSet<>(COMMON_PARAMETERS);
		allowed.addAll(tab.parameters);
		HttpUrl.Builder builder = parsedUrl.newBuilder().addPathSegment(tab.endpoint);
		for (Map.Entry<String, String> parameter : parameters.entrySet())
		{
			if (!allowed.contains(parameter.getKey()))
			{
				throw new IllegalArgumentException("Parameter " + parameter.getKey() + " is not valid for " + tab);
			}
			if (parameter.getValue() != null && !parameter.getValue().isEmpty())
			{
				validateValue(tab, parameter.getKey(), parameter.getValue());
				builder.addQueryParameter(parameter.getKey(), parameter.getValue());
			}
		}
		return builder.build();
	}

	private static void validateValue(Tab tab, String key, String value)
	{
		if (key.equals("sort") && !tab.sorts.contains(value))
		{
			throw new IllegalArgumentException("Sort " + value + " is not valid for " + tab);
		}
		if (key.equals("direction") && !value.equals("asc") && !value.equals("desc"))
		{
			throw new IllegalArgumentException("Direction must be asc or desc");
		}
		if (key.equals("membership") && !setOf("all", "p2p", "f2p").contains(value))
		{
			throw new IllegalArgumentException("Membership must be all, p2p, or f2p");
		}
		if (key.equals("risk") && !setOf("conservative", "balanced", "aggressive").contains(value))
		{
			throw new IllegalArgumentException("Risk must be conservative, balanced, or aggressive");
		}
		if (key.equals("mode") && !setOf("instant", "patient").contains(value))
		{
			throw new IllegalArgumentException("Buy mode must be instant or patient");
		}
		if (key.equals("radar") && !setOf("all", "dump", "pump").contains(value))
		{
			throw new IllegalArgumentException("Radar must be all, dump, or pump");
		}
		if (key.equals("profitable") && !value.equals("true"))
		{
			throw new IllegalArgumentException("Profitable can only be sent as true");
		}
		if (key.equals("cash") || key.equals("limit") || key.equals("offset"))
		{
			try
			{
				int numeric = Integer.parseInt(value);
				if (numeric < 0 || key.equals("limit") && (numeric < 1 || numeric > 100))
				{
					throw new IllegalArgumentException(key + " is outside the supported range");
				}
			}
			catch (NumberFormatException exception)
			{
				throw new IllegalArgumentException(key + " must be a whole number");
			}
			return;
		}
		if (!key.equals("q") && !key.equals("sort") && !key.equals("direction")
			&& !key.equals("membership") && !key.equals("risk") && !key.equals("mode")
			&& !key.equals("radar") && !key.equals("profitable"))
		{
			try
			{
				new BigDecimal(value);
			}
			catch (NumberFormatException exception)
			{
				throw new IllegalArgumentException(key + " must be a number");
			}
		}
	}

	private String readError(String raw, int statusCode)
	{
		try
		{
			ApiError error = gson.fromJson(raw, ApiError.class);
			if (error != null)
			{
				String message = nonEmpty(error.error) ? error.error : error.message;
				if (nonEmpty(message))
				{
					return truncate(message.trim(), 180);
				}
			}
		}
		catch (JsonParseException ignored)
		{
			if (raw != null && !raw.trim().isEmpty())
			{
				return truncate(raw.trim(), 180);
			}
		}
		return "Request failed (HTTP " + statusCode + ")";
	}

	private static boolean nonEmpty(String value)
	{
		return value != null && !value.trim().isEmpty();
	}

	private static String truncate(String value, int maxLength)
	{
		return value.length() <= maxLength ? value : value.substring(0, maxLength - 3) + "...";
	}

	private static Set<String> setOf(String... values)
	{
		return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(values)));
	}

	enum Tab
	{
		FLIPS("flips", "Flips",
			setOf("risk", "profitable", "minPrice", "maxPrice", "minProfit", "maxProfit",
				"minRoi", "maxRoi", "minLimit", "maxLimit", "minPotential", "maxPotential",
				"minConfidence", "maxConfidence", "minMomentum", "maxMomentum"),
			setOf("potential", "profit", "roi", "volume", "low", "limit", "confidence", "momentum", "name")),
		ALCH("alch", "High Alch",
			setOf("mode", "profitable", "minPrice", "maxPrice", "minProfit", "maxProfit",
				"minRoi", "maxRoi", "minHourly", "maxHourly", "minLimit", "maxLimit"),
			setOf("alchProfit", "alchRoi", "alchHourly", "alchLimitProfit", "buyPrice", "limit", "volume", "name")),
		FLUX("flux", "Market Flux",
			setOf("radar", "minChange", "maxChange", "minSpike", "maxSpike",
				"minRecentVolume", "maxRecentVolume", "minConfidence", "maxConfidence",
				"minMomentum", "maxMomentum"),
			setOf("volumeSpike", "fluxChange", "momentum", "recentVolume", "volume", "confidence", "name"));

		final String endpoint;
		final String label;
		final Set<String> parameters;
		final Set<String> sorts;

		Tab(String endpoint, String label, Set<String> parameters, Set<String> sorts)
		{
			this.endpoint = endpoint;
			this.label = label;
			this.parameters = parameters;
			this.sorts = sorts;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	interface Callback
	{
		void onSuccess(FlipSuggestionsResponse response);

		void onFailure(IOException exception, int statusCode);
	}

	static final class ApiException extends IOException
	{
		ApiException(int statusCode, String message)
		{
			super(message);
		}
	}

	static final class ApiError
	{
		String error;
		String message;
	}

	static final class FlipSuggestionsResponse
	{
		String priceUpdatedAt;
		Integer total;
		Integer count;
		Integer offset;
		Integer limit;
		List<FlipSuggestion> items;
	}

	static final class FlipSuggestion
	{
		String id;
		String name;
		String iconUrl;
		String itemPath;
		Boolean members;
		Long buyPrice;
		Long sellPrice;
		Long margin;
		Long geTax;
		Long netProfit;
		Double roiPercent;
		Long buyLimit4h;
		Long profitPerLimit;
		Long affordableQuantity;
		Long budgetedProfit;
		Long volume24h;
		Long volume5m;
		Double confidence;
		Double momentumPercent;
		Long lastTrade;

		Long alchValue;
		Long totalCost;
		Long profitPerAlch;
		Long hourlyProfitEstimate;

		String signal;
		Long instantBuyPrice;
		Long instantSellPrice;
		Double priceChangePercent;
		Double volumeSpike;
	}
}
