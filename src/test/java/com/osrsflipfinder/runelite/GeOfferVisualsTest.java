package com.osrsflipfinder.runelite;

import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.client.ui.ColorScheme;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.junit.MockitoJUnitRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@RunWith(MockitoJUnitRunner.class)
public class GeOfferVisualsTest
{
	@Test
	public void identifiesBuyAndSellSidesIncludingCompletedOffers()
	{
		assertEquals(GeOfferVisuals.Side.BUY, GeOfferVisuals.sideFor(GrandExchangeOfferState.BUYING));
		assertEquals(GeOfferVisuals.Side.BUY, GeOfferVisuals.sideFor(GrandExchangeOfferState.BOUGHT));
		assertEquals(GeOfferVisuals.Side.SELL, GeOfferVisuals.sideFor(GrandExchangeOfferState.SELLING));
		assertEquals(GeOfferVisuals.Side.SELL, GeOfferVisuals.sideFor(GrandExchangeOfferState.SOLD));
		assertNull(GeOfferVisuals.sideFor(GrandExchangeOfferState.EMPTY));
	}

	@Test
	public void estimatesBuyOfferProfitAfterTaxUsingCachedWikiPrices()
	{
		long now = System.currentTimeMillis();
		GrandExchangeOffer offer = offer(GrandExchangeOfferState.BUYING, 1_100, 4151, 0, 0);

		Long net = GeOfferVisuals.estimatedNetPerItem(offer, price(4151, 1_000, 1_200, now - 1_000), now);

		assertEquals(Long.valueOf(1_200 - 1_000 - GeTax.geTaxPerItem(1_200, 4151)), net);
		assertTrue(net > 0);
	}

	@Test
	public void returnsNoProfitEstimateForCompletedOrStaleOffers()
	{
		long now = System.currentTimeMillis();
		WikiPriceClient.WikiItemPrice freshPrice = price(4151, 1_000, 1_200, now - 1_000);

		assertNull(GeOfferVisuals.estimatedNetPerItem(
			offerState(GrandExchangeOfferState.BOUGHT, 4151),
			freshPrice,
			now
		));
		assertNull(GeOfferVisuals.estimatedNetPerItem(
			offerState(GrandExchangeOfferState.BUYING, 4151),
			price(4151, 1_000, 1_200, now - 16 * 60_000L),
			now
		));
		assertEquals(ColorScheme.MEDIUM_GRAY_COLOR, GeOfferVisuals.profitabilityColor(null));
	}

	@Test
	public void treatsZeroNetAsUnprofitable()
	{
		assertEquals(PluginUi.NEGATIVE, GeOfferVisuals.profitabilityColor(0L));
		assertEquals(PluginUi.NEGATIVE, GeOfferVisuals.profitabilityColor(-1L));
		assertEquals(PluginUi.GOLD, GeOfferVisuals.sideColor(GeOfferVisuals.Side.BUY));
		assertEquals(ColorScheme.LIGHT_GRAY_COLOR, GeOfferVisuals.sideColor(GeOfferVisuals.Side.SELL));
	}

	private static GrandExchangeOffer offer(
		GrandExchangeOfferState state,
		long limitPrice,
		int itemId,
		int quantityFilled,
		long spent
	)
	{
		GrandExchangeOffer offer = mock(GrandExchangeOffer.class);
		when(offer.getState()).thenReturn(state);
		when(offer.getPrice()).thenReturn(limitPrice);
		when(offer.getItemId()).thenReturn(itemId);
		when(offer.getQuantitySold()).thenReturn(quantityFilled);
		if (quantityFilled > 0)
		{
			when(offer.getSpent()).thenReturn(spent);
		}
		return offer;
	}

	private static GrandExchangeOffer offerState(GrandExchangeOfferState state, int itemId)
	{
		GrandExchangeOffer offer = mock(GrandExchangeOffer.class);
		when(offer.getState()).thenReturn(state);
		when(offer.getItemId()).thenReturn(itemId);
		return offer;
	}

	private static WikiPriceClient.WikiItemPrice price(int itemId, long buy, long sell, long updatedAt)
	{
		WikiPriceClient.PriceWindow window =
			new WikiPriceClient.PriceWindow(buy, sell, sell - buy, 0, 0, 0);
		return new WikiPriceClient.WikiItemPrice(
			itemId,
			"Test item",
			true,
			70,
			updatedAt,
			window,
			null,
			null
		);
	}
}
