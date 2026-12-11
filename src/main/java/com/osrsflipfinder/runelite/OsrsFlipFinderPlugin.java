package com.osrsflipfinder.runelite;

import java.awt.image.BufferedImage;
import com.google.inject.Provides;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.util.ImageUtil;

@Slf4j
@PluginDescriptor(
	name = "OSRS Flips",
	description = "Browse Wiki market prices and GP Pilot flip suggestions.",
	tags = {"grand exchange", "flipping", "ge", "market", "prices"}
)
public class OsrsFlipFinderPlugin extends Plugin
{
	@Provides
	FlipFinderConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(FlipFinderConfig.class);
	}

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private WikiMarketPanel panel;

	@Inject
	private FlipSuggestionsPanel suggestionsPanel;

	private NavigationButton wikiNavButton;
	private NavigationButton suggestionsNavButton;

	@Override
	protected void startUp()
	{
		suggestionsPanel.start();
		panel.start();
		suggestionsNavButton = NavigationButton.builder()
			.tooltip("Flip Suggestions")
			.icon(loadIcon())
			.priority(6)
			.panel(suggestionsPanel)
			.build();
		wikiNavButton = NavigationButton.builder()
			.tooltip("Wiki Market")
			.icon(loadIcon())
			.priority(7)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(suggestionsNavButton);
		clientToolbar.addNavigation(wikiNavButton);
		log.debug("OSRS Flips plugin started");
	}

	@Override
	protected void shutDown()
	{
		panel.shutdown();
		suggestionsPanel.shutdown();
		clientToolbar.removeNavigation(wikiNavButton);
		clientToolbar.removeNavigation(suggestionsNavButton);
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
