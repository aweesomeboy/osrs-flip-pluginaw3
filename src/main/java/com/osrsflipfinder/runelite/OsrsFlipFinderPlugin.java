package com.osrsflipfinder.runelite;

import java.awt.image.BufferedImage;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.util.ImageUtil;

@Slf4j
@PluginDescriptor(
	name = "OSRS Flips",
	description = "Browse local flip margins using live prices from the Old School RuneScape Wiki.",
	tags = {"grand exchange", "flipping", "ge", "market", "prices"}
)
public class OsrsFlipFinderPlugin extends Plugin
{
	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private WikiMarketPanel panel;

	private NavigationButton navButton;

	@Override
	protected void startUp()
	{
		panel.start();
		navButton = NavigationButton.builder()
			.tooltip("OSRS Flips")
			.icon(loadIcon())
			.priority(6)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);
		log.debug("OSRS Flips plugin started");
	}

	@Override
	protected void shutDown()
	{
		panel.shutdown();
		clientToolbar.removeNavigation(navButton);
		log.debug("OSRS Flips plugin stopped");
	}

	private static BufferedImage loadIcon()
	{
		try
		{
			return ImageUtil.loadImageResource(OsrsFlipFinderPlugin.class, "icon.png");
		}
		catch (RuntimeException ex)
		{
			log.debug("Using fallback plugin icon", ex);
			BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
			for (int x = 0; x < 16; x++)
			{
				for (int y = 0; y < 16; y++)
				{
					image.setRGB(x, y, 0xFFD9B45B);
				}
			}
			return image;
		}
	}
}
