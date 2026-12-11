package com.osrsflipfinder.runelite;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class WikiPriceClientTest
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
	public void fetchesWikiDataAndCalculatesAfterTaxMargin() throws Exception
	{
		server.enqueue(new MockResponse().setBody(
			"[{\"id\":4151,\"name\":\"Abyssal whip\",\"members\":true,\"limit\":70}]"
		));
		server.enqueue(new MockResponse().setBody(
			"{\"data\":{\"4151\":{\"high\":125,\"highTime\":100,\"low\":95,\"lowTime\":101}}}"
		));
		server.enqueue(new MockResponse().setBody(
			"{\"timestamp\":200,\"data\":{\"4151\":{\"avgHighPrice\":120,\"highPriceVolume\":8,"
				+ "\"avgLowPrice\":100,\"lowPriceVolume\":12}}}"
		));

		WikiPriceClient client = new WikiPriceClient(
			new OkHttpClient(),
			new Gson(),
			server.url("/api/v1/osrs").toString().replaceAll("/$", "")
		);
		WikiPriceClient.MarketSnapshot snapshot = client.fetchMarket();

		assertEquals(1, snapshot.items.size());
		WikiPriceClient.WikiItemPrice item = snapshot.items.get(0);
		assertEquals(4151, item.id);
		assertEquals(100L, item.buyPrice);
		assertEquals(120L, item.sellPrice);
		assertEquals(18L, item.netProfit);
		assertEquals(18.0, item.netRoi, 0.001);
		assertEquals(20L, item.volume5m);
		assertTrue(item.members);
		assertEquals(70, item.buyLimit.intValue());
		assertEquals(200_000L, snapshot.updatedAtMs);

		RecordedRequest mapping = server.takeRequest(1, TimeUnit.SECONDS);
		RecordedRequest latest = server.takeRequest(1, TimeUnit.SECONDS);
		RecordedRequest fiveMinute = server.takeRequest(1, TimeUnit.SECONDS);
		assertEquals("/api/v1/osrs/mapping", mapping.getPath());
		assertEquals("/api/v1/osrs/latest", latest.getPath());
		assertEquals("/api/v1/osrs/5m", fiveMinute.getPath());
		assertTrue(mapping.getHeader("User-Agent").contains("osrs-flip-plugin"));
	}

	@Test
	public void fallsBackToLatestPricesAndSkipsMissingPriceItems() throws Exception
	{
		server.enqueue(new MockResponse().setBody(
			"[{\"id\":4151,\"name\":\"Abyssal whip\",\"members\":true},"
				+ "{\"id\":2,\"name\":\"Cannonball\",\"members\":false}]"
		));
		server.enqueue(new MockResponse().setBody(
			"{\"data\":{\"4151\":{\"high\":1000,\"highTime\":50,\"low\":900,\"lowTime\":51},"
				+ "\"2\":{\"high\":null,\"low\":null}}}"
		));
		server.enqueue(new MockResponse().setBody("{\"timestamp\":60,\"data\":{}}"));

		WikiPriceClient client = new WikiPriceClient(
			new OkHttpClient(),
			new Gson(),
			server.url("/api/v1/osrs").toString().replaceAll("/$", "")
		);
		WikiPriceClient.MarketSnapshot snapshot = client.fetchMarket();

		assertEquals(1, snapshot.items.size());
		assertEquals(900L, snapshot.items.get(0).buyPrice);
		assertEquals(1000L, snapshot.items.get(0).sellPrice);
		assertEquals(0L, snapshot.items.get(0).maxNetProfit);
	}

	@Test
	public void acceptsLatestPricesAboveIntegerRange() throws Exception
	{
		server.enqueue(new MockResponse().setBody(
			"[{\"id\":4151,\"name\":\"Abyssal whip\",\"members\":true,\"limit\":70}]"
		));
		server.enqueue(new MockResponse().setBody(
			"{\"data\":{\"4151\":{\"high\":8300000000,\"highTime\":100,"
				+ "\"low\":8075000000,\"lowTime\":100}}}"
		));
		server.enqueue(new MockResponse().setBody("{\"timestamp\":100,\"data\":{}}"));

		WikiPriceClient client = new WikiPriceClient(
			new OkHttpClient(),
			new Gson(),
			server.url("/api/v1/osrs").toString().replaceAll("/$", "")
		);
		WikiPriceClient.MarketSnapshot snapshot = client.fetchMarket();

		assertEquals(1, snapshot.items.size());
		assertEquals(8075000000L, snapshot.items.get(0).buyPrice);
		assertEquals(8300000000L, snapshot.items.get(0).sellPrice);
	}

	@Test
	public void reportsEndpointForInvalidPayload() throws Exception
	{
		server.enqueue(new MockResponse().setBody(
			"[{\"id\":4151,\"name\":\"Abyssal whip\",\"members\":true,\"limit\":70}]"
		));
		server.enqueue(new MockResponse().setBody(
			"{\"data\":{\"4151\":{\"high\":\"not-a-price\",\"low\":100}}}"
		));

		WikiPriceClient client = new WikiPriceClient(
			new OkHttpClient(),
			new Gson(),
			server.url("/api/v1/osrs").toString().replaceAll("/$", "")
		);
		try
		{
			client.fetchMarket();
		}
		catch (IOException ex)
		{
			assertTrue(ex.getMessage().contains("/latest"));
			return;
		}
		throw new AssertionError("Expected the invalid latest-price payload to be reported");
	}

	@Test
	public void reportsWikiHttpErrors() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(503));
		WikiPriceClient client = new WikiPriceClient(
			new OkHttpClient(),
			new Gson(),
			server.url("/api/v1/osrs").toString().replaceAll("/$", "")
		);

		try
		{
			client.fetchMarket();
		}
		catch (IOException ex)
		{
			assertTrue(ex.getMessage().contains("503"));
			return;
		}
		throw new AssertionError("Expected the Wiki API error to be reported");
	}
}
