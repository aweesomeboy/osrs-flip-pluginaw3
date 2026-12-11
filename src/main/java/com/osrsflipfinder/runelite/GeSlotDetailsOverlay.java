package com.osrsflipfinder.runelite;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

/** Shows cached flip economics for a selected offer slot or current offer setup item. */
class GeSlotDetailsOverlay extends OverlayPanel
{
	private static final int PANEL_WIDTH = 300;
	private static final int EDGE_PADDING = 8;
	private static final int GAP_FROM_GE = 10;
	private static final long MAX_FRESH_PRICE_AGE_MS = 15L * 60L * 1000L;
	private static final Color PANEL_BACKGROUND = new Color(15, 17, 21, 225);

	private final Client client;
	private final GeSlotSelectionListener selection;
	private final WikiPriceClient priceClient;
	private final ItemManager itemManager;

	@Inject
	GeSlotDetailsOverlay(
		Client client,
		GeSlotSelectionListener selection,
		WikiPriceClient priceClient,
		ItemManager itemManager
	)
	{
		this.client = client;
		this.selection = selection;
		this.priceClient = priceClient;
		this.itemManager = itemManager;
		setPosition(OverlayPosition.TOP_LEFT);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		panelComponent.setPreferredSize(new Dimension(PANEL_WIDTH, 0));
		panelComponent.setBackgroundColor(PANEL_BACKGROUND);
		panelComponent.setBorder(new Rectangle(7, 6, 7, 6));
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		panelComponent.getChildren().clear();
		if (!GeItemResolver.isGeOpen(client))
		{
			selection.clearSelection();
			return null;
		}

		boolean setupVisible = GeItemResolver.isSetupVisible(client);
		GrandExchangeOffer offer = setupVisible ? null : selectedOffer();
		int itemId = setupVisible ? GeItemResolver.resolve(client)
			: offer == null ? -1 : offer.getItemId();
		if (itemId <= 0)
		{
			return null;
		}

		Widget geWindow = client.getWidget(InterfaceID.GeOffers.UNIVERSE);
		if (geWindow == null || geWindow.isSelfHidden() || geWindow.getBounds() == null)
		{
			return null;
		}
		Rectangle bounds = geWindow.getBounds();
		setPreferredLocation(new Point(
			Math.max(EDGE_PADDING, bounds.x - PANEL_WIDTH - GAP_FROM_GE),
			Math.max(EDGE_PADDING, bounds.y)
		));

		String name = itemManager.getItemComposition(itemId).getName();
		if (name == null || name.trim().isEmpty())
		{
			name = "Item " + offer.getItemId();
		}
		panelComponent.getChildren().add(TitleComponent.builder()
			.text(name.length() > 28 ? name.substring(0, 27) + "…" : name)
			.color(Color.WHITE)
			.build());

		if (setupVisible)
		{
			addSetupDetails(client.getVarbitValue(VarbitID.GE_NEWOFFER_TYPE) != 1);
		}
		else
		{
			addOfferDetails(offer);
		}
		WikiPriceClient.WikiItemPrice price = priceClient.cachedPrice(itemId);
		if (price == null)
		{
			addLine("Market data", "Waiting for Wiki prices", ColorScheme.LIGHT_GRAY_COLOR);
		}
		else
		{
			addPriceDetails(price);
		}
		addLine("Estimates use market averages; actual fills vary.", "", ColorScheme.LIGHT_GRAY_COLOR);
		return super.render(graphics);
	}

	private GrandExchangeOffer selectedOffer()
	{
		int slot = selection.selectedSlot();
		GrandExchangeOffer[] offers = client.getGrandExchangeOffers();
		if (slot < 0 || offers == null || slot >= offers.length)
		{
			return null;
		}

		GrandExchangeOffer offer = offers[slot];
		if (offer == null || offer.getState() == GrandExchangeOfferState.EMPTY || offer.getItemId() <= 0)
		{
			selection.clearSelection();
			return null;
		}
		return offer;
	}

	private void addSetupDetails(boolean isBuy)
	{
		addLine("Offer setup", isBuy ? "Buy" : "Sell", PluginUi.GOLD);
		addLine("Market quotes", "Wiki 5m / 1h / 24h", ColorScheme.LIGHT_GRAY_COLOR);
	}

	private void addOfferDetails(GrandExchangeOffer offer)
	{
		String side = offer.getState() == GrandExchangeOfferState.BUYING
			|| offer.getState() == GrandExchangeOfferState.BOUGHT
			|| offer.getState() == GrandExchangeOfferState.CANCELLED_BUY
			? "Buy" : "Sell";
		addLine("Offer", side + " · " + offer.getState().toString().replace('_', ' '), PluginUi.GOLD);
		addLine("Offer price", MarketFormat.gp(GeOfferPricing.limitPrice(offer)) + " gp", Color.WHITE);
		addLine("Filled", offer.getQuantitySold() + " / " + offer.getTotalQuantity(), Color.WHITE);
		if (offer.getQuantitySold() > 0)
		{
			addLine("Average fill", MarketFormat.gp(GeOfferPricing.unitPrice(offer)) + " gp", Color.WHITE);
		}
	}

	private void addPriceDetails(WikiPriceClient.WikiItemPrice price)
	{
		addWindowLine("5m average", price.fiveMinutes);
		addWindowLine("1h average", price.oneHour);
		addWindowLine("24h average", price.twentyFourHours);

		if (price.fiveMinutes != null)
		{
			Color profitColor = price.fiveMinutes.netProfit > 0 ? PluginUi.POSITIVE : PluginUi.NEGATIVE;
			addLine("Net / item", MarketFormat.signedGp(price.fiveMinutes.netProfit) + " gp", profitColor);
			addLine("Net ROI", MarketFormat.percent(price.fiveMinutes.netRoi), profitColor);
			addLine("5m volume", formatQuantity(price.fiveMinutes.volume()), Color.WHITE);
		}
		if (price.buyLimit != null && price.buyLimit > 0 && price.fiveMinutes != null)
		{
			addLine("4h limit", String.valueOf(price.buyLimit), Color.WHITE);
			addLine(
				"Net at limit",
				MarketFormat.signedGp(price.fiveMinutes.profitAtLimit(price.buyLimit)) + " gp",
				price.fiveMinutes.netProfit > 0 ? PluginUi.POSITIVE : PluginUi.NEGATIVE
			);
		}
		if (price.twentyFourHours != null)
		{
			addLine("24h volume", formatQuantity(price.twentyFourHours.volume()), Color.WHITE);
		}

		long ageMs = System.currentTimeMillis() - price.priceUpdatedAtMs;
		boolean stale = price.priceUpdatedAtMs > 0 && ageMs > MAX_FRESH_PRICE_AGE_MS;
		String freshness = price.priceUpdatedAtMs <= 0
			? "Unknown"
			: stale ? "Stale" : "Updated " + MarketFormat.updatedClock(price.priceUpdatedAtMs);
		addLine("Price data", freshness, stale ? PluginUi.WARNING : ColorScheme.LIGHT_GRAY_COLOR);
	}

	private void addWindowLine(String label, WikiPriceClient.PriceWindow window)
	{
		if (window == null)
		{
			addLine(label, "Unavailable", ColorScheme.MEDIUM_GRAY_COLOR);
			return;
		}
		addLine(
			label + " buy / sell",
			MarketFormat.gp(window.buyPrice) + " / " + MarketFormat.gp(window.sellPrice) + " gp",
			Color.WHITE
		);
	}

	private void addLine(String label, String value, Color valueColor)
	{
		panelComponent.getChildren().add(LineComponent.builder()
			.left(label)
			.right(value)
			.rightColor(valueColor)
			.build());
	}

	private static String formatQuantity(long quantity)
	{
		return String.format("%,d", quantity);
	}
}
