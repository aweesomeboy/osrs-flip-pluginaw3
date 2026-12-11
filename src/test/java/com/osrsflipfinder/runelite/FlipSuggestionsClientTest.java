package com.osrsflipfinder.runelite;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class FlipSuggestionsClientTest
{
	private MockWebServer server;

	@Before
	public void setUp() throws IOException
	{
		server = new MockWebServer();
		server.start();
	}

	@After
	public void tearDown() throws IOException
	{
		server.shutdown();
	}

	@Test
	public void sendsFlipFiltersAndParsesNullableSuggestionFields() throws Exception
	{
		server.enqueue(new MockResponse().setBody(
			"{\"priceUpdatedAt\":\"2026-12-11T19:14:39.024Z\",\"total\":1,\"count\":1,\"offset\":0,\"limit\":50,"
				+ "\"filters\":{},\"items\":[{\"id\":4151,\"name\":\"Abyssal whip\","
				+ "\"buyPrice\":1000000,\"sellPrice\":1100000,\"netProfit\":45000,"
				+ "\"roiPercent\":4.5,\"buyLimit4h\":70,\"volume24h\":1200,"
				+ "\"confidence\":null,\"momentumPercent\":null}]}"
		));
		FlipSuggestionsClient client = client();
		Map<String, String> parameters = new LinkedHashMap<>();
		parameters.put("cash", "1000000");
		parameters.put("q", "Abyssal whip");
		parameters.put("membership", "p2p");
		parameters.put("minVolume", "500");
		parameters.put("minRoi", "12");
		parameters.put("minProfit", "2000");
		parameters.put("risk", "aggressive");
		parameters.put("profitable", "true");
		parameters.put("sort", "potential");
		parameters.put("direction", "desc");
		parameters.put("limit", "50");
		parameters.put("offset", "0");

		CompletableFuture<FlipSuggestionsClient.FlipSuggestionsResponse> responseFuture = new CompletableFuture<>();
		client.fetch(FlipSuggestionsClient.Tab.FLIPS, parameters, callback(responseFuture));

		RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
		assertEquals("/api/public/flips", request.getRequestUrl().encodedPath());
		assertEquals("1000000", request.getRequestUrl().queryParameter("cash"));
		assertEquals("Abyssal whip", request.getRequestUrl().queryParameter("q"));
		assertEquals("p2p", request.getRequestUrl().queryParameter("membership"));
		assertEquals("500", request.getRequestUrl().queryParameter("minVolume"));
		assertEquals("12", request.getRequestUrl().queryParameter("minRoi"));
		assertEquals("2000", request.getRequestUrl().queryParameter("minProfit"));
		assertEquals("aggressive", request.getRequestUrl().queryParameter("risk"));
		assertEquals("true", request.getRequestUrl().queryParameter("profitable"));
		assertEquals("potential", request.getRequestUrl().queryParameter("sort"));
		assertEquals("desc", request.getRequestUrl().queryParameter("direction"));

		FlipSuggestionsClient.FlipSuggestionsResponse response = responseFuture.get(5, TimeUnit.SECONDS);
		assertEquals("2026-12-11T19:14:39.024Z", response.priceUpdatedAt);
		assertEquals(Integer.valueOf(1), response.total);
		assertEquals(1, response.items.size());
		FlipSuggestionsClient.FlipSuggestion item = response.items.get(0);
		assertEquals("Abyssal whip", item.name);
		assertEquals(Long.valueOf(1_000_000L), item.buyPrice);
		assertEquals(Long.valueOf(45_000L), item.netProfit);
		assertEquals(Double.valueOf(4.5), item.roiPercent);
		assertEquals(Long.valueOf(70L), item.buyLimit4h);
		assertNull(item.confidence);
		assertNull(item.momentumPercent);
	}

	@Test
	public void routesAndSortsEachTabUsingItsOwnAllowlist()
	{
		FlipSuggestionsClient client = client();
		Map<String, String> alch = Map.of("mode", "patient", "sort", "alchHourly", "direction", "asc",
			"minHourly", "1000");
		Map<String, String> flux = Map.of("radar", "dump", "sort", "volumeSpike", "direction", "desc",
			"minSpike", "2", "maxRecentVolume", "500", "minConfidence", "70", "limit", "100");

		assertEquals("/api/public/alch", client.buildUrl(FlipSuggestionsClient.Tab.ALCH, alch).encodedPath());
		okhttp3.HttpUrl fluxUrl = client.buildUrl(FlipSuggestionsClient.Tab.FLUX, flux);
		assertEquals("/api/public/flux", fluxUrl.encodedPath());
		assertEquals("70", fluxUrl.queryParameter("minConfidence"));
		assertEquals("100", fluxUrl.queryParameter("limit"));
	}

	@Test(expected = IllegalArgumentException.class)
	public void rejectsParametersNotSupportedByTheActiveTab()
	{
		client().buildUrl(FlipSuggestionsClient.Tab.FLUX,
			Map.of("risk", "balanced", "sort", "volumeSpike", "direction", "desc"));
	}

	@Test(expected = IllegalArgumentException.class)
	public void rejectsSortValuesFromAnotherTab()
	{
		client().buildUrl(FlipSuggestionsClient.Tab.FLUX,
			Map.of("sort", "potential", "direction", "desc"));
	}

	@Test
	public void exposesServerErrorMessageForBadRequest() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(400)
			.setBody("{\"error\":\"Unknown parameter: minPotential\"}"));
		CompletableFuture<String> messageFuture = new CompletableFuture<>();
		client().fetch(FlipSuggestionsClient.Tab.FLIPS,
			Map.of("sort", "potential", "direction", "desc"),
			new FlipSuggestionsClient.Callback()
			{
				@Override
				public void onSuccess(FlipSuggestionsClient.FlipSuggestionsResponse response)
				{
					messageFuture.complete("unexpected success");
				}

				@Override
				public void onFailure(IOException exception, int statusCode)
				{
					messageFuture.complete(statusCode + ":" + exception.getMessage());
				}
			});

		assertEquals("400:Unknown parameter: minPotential", messageFuture.get(5, TimeUnit.SECONDS));
	}

	@Test
	public void reportsGatewayErrorsWithTheirStatusCode() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(502).setBody("{\"error\":\"upstream down\"}"));
		CompletableFuture<Integer> statusFuture = new CompletableFuture<>();
		client().fetch(FlipSuggestionsClient.Tab.FLIPS,
			Map.of("sort", "potential", "direction", "desc"),
			new FlipSuggestionsClient.Callback()
			{
				@Override
				public void onSuccess(FlipSuggestionsClient.FlipSuggestionsResponse response)
				{
					statusFuture.complete(-1);
				}

				@Override
				public void onFailure(IOException exception, int statusCode)
				{
					statusFuture.complete(statusCode);
				}
			});

		assertEquals(Integer.valueOf(502), statusFuture.get(5, TimeUnit.SECONDS));
	}

	private FlipSuggestionsClient client()
	{
		return new FlipSuggestionsClient(
			new OkHttpClient(),
			new Gson(),
			server.url("/api/public").toString()
		);
	}

	private static FlipSuggestionsClient.Callback callback(
		CompletableFuture<FlipSuggestionsClient.FlipSuggestionsResponse> responseFuture
	)
	{
		return new FlipSuggestionsClient.Callback()
		{
			@Override
			public void onSuccess(FlipSuggestionsClient.FlipSuggestionsResponse response)
			{
				responseFuture.complete(response);
			}

			@Override
			public void onFailure(IOException exception, int statusCode)
			{
				responseFuture.completeExceptionally(exception);
			}
		};
	}
}
