package com.osrsflipfinder.runelite;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Display-only status and estimated-profit colors on the GE slot grid.
 * Hidden while offer details or setup are open.
 */
class GeSlotHighlightOverlay extends Overlay
{
	private final Client client;
	private final FlipFinderConfig config;
	private final WikiPriceClient priceClient;

	@Inject
	GeSlotHighlightOverlay(
		Client client,
		FlipFinderConfig config,
		WikiPriceClient priceClient
	)
	{
		this.client = client;
		this.config = config;
		this.priceClient = priceClient;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.enableGeSlotHighlights())
		{
			return null;
		}

		if (!GeItemResolver.isSlotGridVisible(client))
		{
			return null;
		}

		Widget universe = client.getWidget(InterfaceID.GeOffers.UNIVERSE);
		if (universe == null || universe.isSelfHidden())
		{
			return null;
		}

		Rectangle geWindow = universe.getBounds();
		if (geWindow == null || geWindow.width <= 0 || geWindow.height <= 0)
		{
			return null;
		}

		GrandExchangeOffer[] offers = client.getGrandExchangeOffers();
		if (offers == null || offers.length == 0)
		{
			return null;
		}

		List<ColoredRect> highlights = new ArrayList<>();

		long nowMillis = System.currentTimeMillis();
		for (int slot = 0; slot < Math.min(GeSlotBounds.SLOT_COUNT, offers.length); slot++)
		{
			GrandExchangeOffer offer = offers[slot];
			if (GeSlotSnapshot.from(slot, offer).isEmpty())
			{
				continue;
			}

			GeOfferVisuals.Side side = GeOfferVisuals.sideFor(offer.getState());
			if (side == null)
			{
				continue;
			}

			Rectangle canvas = GeSlotBounds.boundsForSlot(client, slot);
			if (canvas == null || !geWindow.intersects(canvas))
			{
				continue;
			}

			Color profitability = GeOfferVisuals.profitabilityColor(
				GeOfferVisuals.estimatedNetPerItem(offer, priceClient.cachedPrice(offer.getItemId()), nowMillis)
			);
			highlights.add(new ColoredRect(canvas, profitability, GeOfferVisuals.sideColor(side)));
		}

		if (highlights.isEmpty())
		{
			return null;
		}

		Rectangle union = highlights.get(0).bounds;
		for (int i = 1; i < highlights.size(); i++)
		{
			union = union.union(highlights.get(i).bounds);
		}

		setPreferredLocation(new Point(union.x, union.y));

		Graphics2D overlayGraphics = (Graphics2D) graphics.create();
		try
		{
			overlayGraphics.setStroke(new BasicStroke(2f));
			for (ColoredRect highlight : highlights)
			{
				Rectangle r = highlight.bounds;
				int x = r.x - union.x;
				int y = r.y - union.y;
				overlayGraphics.setColor(highlight.borderColor);
				overlayGraphics.drawRoundRect(x, y, r.width, r.height, 6, 6);
				overlayGraphics.setColor(highlight.sideColor);
				overlayGraphics.fillRoundRect(x + 3, y + 3, 3, Math.max(1, r.height - 6), 3, 3);
			}
		}
		finally
		{
			overlayGraphics.dispose();
		}

		return new Dimension(union.width, union.height);
	}

	private static final class ColoredRect
	{
		final Rectangle bounds;
		final Color borderColor;
		final Color sideColor;

		ColoredRect(Rectangle bounds, Color borderColor, Color sideColor)
		{
			this.bounds = bounds;
			this.borderColor = borderColor;
			this.sideColor = sideColor;
		}
	}
}
