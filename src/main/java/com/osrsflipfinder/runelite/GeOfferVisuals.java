package com.osrsflipfinder.runelite;

import java.awt.Color;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.client.ui.ColorScheme;

/** Display-only side and estimated-profit colors for occupied GE offer slots. */
final class GeOfferVisuals
{
	private static final long MAX_PRICE_AGE_MS = 15L * 60L * 1000L;

	private GeOfferVisuals()
	{
	}

	static Side sideFor(GrandExchangeOfferState state)
	{
		switch (state)
		{
			case BUYING:
			case BOUGHT:
			case CANCELLED_BUY:
				return Side.BUY;
			case SELLING:
			case SOLD:
			case CANCELLED_SELL:
				return Side.SELL;
			default:
				return null;
		}
	}

	static Long estimatedNetPerItem(GrandExchangeOffer offer, WikiPriceClient.WikiItemPrice price, long nowMillis)
	{
		if (offer == null || price == null || offer.getItemId() != price.id
			|| (offer.getState() != GrandExchangeOfferState.BUYING
			&& offer.getState() != GrandExchangeOfferState.SELLING)
			|| price.priceUpdatedAtMs <= 0 || nowMillis - price.priceUpdatedAtMs > MAX_PRICE_AGE_MS
			|| price.fiveMinutes == null)
		{
			return null;
		}

		long limitPrice = GeOfferPricing.limitPrice(offer);
		if (limitPrice <= 0)
		{
			return null;
		}

		long buyPrice;
		long sellPrice;
		if (offer.getState() == GrandExchangeOfferState.BUYING)
		{
			buyPrice = GeOfferPricing.effectiveBuyForNet(
				limitPrice,
				price.fiveMinutes.buyPrice,
				offer.getQuantitySold(),
				GeOfferPricing.unitPrice(offer)
			);
			sellPrice = price.fiveMinutes.sellPrice;
		}
		else
		{
			buyPrice = price.fiveMinutes.buyPrice;
			sellPrice = GeOfferPricing.effectiveSellForNet(
				limitPrice,
				price.fiveMinutes.sellPrice,
				offer.getQuantitySold(),
				GeOfferPricing.unitPrice(offer)
			);
		}

		if (buyPrice <= 0 || sellPrice <= 0)
		{
			return null;
		}
		return sellPrice - buyPrice - GeTax.geTaxPerItem(sellPrice, price.id);
	}

	static Color profitabilityColor(Long netPerItem)
	{
		if (netPerItem == null)
		{
			return ColorScheme.MEDIUM_GRAY_COLOR;
		}
		return netPerItem > 0 ? PluginUi.POSITIVE : PluginUi.NEGATIVE;
	}

	static Color sideColor(Side side)
	{
		if (side == null)
		{
			return ColorScheme.MEDIUM_GRAY_COLOR;
		}
		return side == Side.BUY ? PluginUi.GOLD : ColorScheme.LIGHT_GRAY_COLOR;
	}

	enum Side
	{
		BUY,
		SELL
	}
}
