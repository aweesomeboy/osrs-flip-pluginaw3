package com.osrsflipfinder.runelite;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.inject.Inject;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

/** Local market browser backed only by the public OSRS Wiki prices API. */
@Slf4j
public class WikiMarketPanel extends PluginPanel
{
	private static final long REFRESH_INTERVAL_SECONDS = 60L;
	private static final int MAX_ROWS = 150;
	private static final String[] SORTS = {"Net / item", "Net ROI", "5m volume"};

	private final WikiPriceClient priceClient;
	private final ItemManager itemManager;
	private final ScheduledExecutorService executorService;
	private final JTextField searchField = PluginUi.textField("");
	private final JComboBox<String> sortField = new JComboBox<>(SORTS);
	private final JCheckBox membersOnly = PluginUi.checkBox("Members only", false);
	private final JLabel statusLabel = PluginUi.caption("Loading Wiki prices...");
	private final JPanel rows = PluginUi.listContainer();
	private volatile List<WikiPriceClient.WikiItemPrice> latestItems = new ArrayList<>();
	private volatile long updatedAtMs;
	private final AtomicBoolean fetchInProgress = new AtomicBoolean();
	private ScheduledFuture<?> refreshTask;

	@Inject
	WikiMarketPanel(
		WikiPriceClient priceClient,
		ItemManager itemManager,
		ScheduledExecutorService executorService
	)
	{
		super();
		this.priceClient = priceClient;
		this.itemManager = itemManager;
		this.executorService = executorService;
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		JLabel intro = PluginUi.hint("Live prices from the Old School RuneScape Wiki. Margins are estimates, not guaranteed fills.");
		searchField.setToolTipText("Filter items by name");
		sortField.setSelectedIndex(0);
		JButton refreshButton = PluginUi.secondaryButton("Refresh");
		refreshButton.addActionListener(e -> refresh());
		searchField.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent e) { render(); }
			@Override
			public void removeUpdate(DocumentEvent e) { render(); }
			@Override
			public void changedUpdate(DocumentEvent e) { render(); }
		});
		sortField.addActionListener(e -> render());
		membersOnly.addActionListener(e -> render());

		add(PluginUi.header("OSRS Flips", "Standalone Wiki-powered market data", null));
		add(intro);
		add(PluginUi.gap(PluginUi.SPACING_SM));
		add(PluginUi.labeledField("Search items", searchField));
		JPanel options = PluginUi.buttonRow(sortField, refreshButton);
		PluginUi.fullWidth(options);
		add(options);
		add(PluginUi.indented(membersOnly));
		add(statusLabel);
		add(PluginUi.gap(PluginUi.SPACING_SM));
		add(rows);
		SidebarContentPanel.lockWidth(this);
	}

	void start()
	{
		refresh();
		if (refreshTask == null)
		{
			refreshTask = executorService.scheduleWithFixedDelay(
				this::refresh,
				REFRESH_INTERVAL_SECONDS,
				REFRESH_INTERVAL_SECONDS,
				TimeUnit.SECONDS
			);
		}
	}

	void shutdown()
	{
		if (refreshTask != null)
		{
			refreshTask.cancel(false);
			refreshTask = null;
		}
	}

	private void refresh()
	{
		if (!fetchInProgress.compareAndSet(false, true))
		{
			return;
		}
		executorService.execute(() ->
		{
			try
			{
				WikiPriceClient.MarketSnapshot snapshot = priceClient.fetchMarket();
				latestItems = snapshot.items;
				updatedAtMs = snapshot.updatedAtMs;
				SwingUtilities.invokeLater(() ->
				{
					statusLabel.setText("Wiki prices updated " + MarketFormat.updatedClock(updatedAtMs)
						+ " · " + latestItems.size() + " items");
					render();
				});
			}
			catch (IOException ex)
			{
				log.warn("Could not refresh OSRS Wiki prices", ex);
				SwingUtilities.invokeLater(() ->
				{
					statusLabel.setText(latestItems.isEmpty()
						? "Could not load Wiki prices: " + ex.getMessage()
						: "Refresh failed; showing last prices from " + MarketFormat.updatedClock(updatedAtMs));
				});
			}
			finally
			{
				fetchInProgress.set(false);
			}
		});
	}

	private void render()
	{
		if (!SwingUtilities.isEventDispatchThread())
		{
			SwingUtilities.invokeLater(this::render);
			return;
		}
		String query = searchField.getText().trim().toLowerCase(Locale.ROOT);
		List<WikiPriceClient.WikiItemPrice> visible = new ArrayList<>();
		for (WikiPriceClient.WikiItemPrice item : latestItems)
		{
			if (item.netProfit <= 0 || (membersOnly.isSelected() && !item.members))
			{
				continue;
			}
			if (!query.isEmpty() && !item.name.toLowerCase(Locale.ROOT).contains(query)
				&& !String.valueOf(item.id).contains(query))
			{
				continue;
			}
			visible.add(item);
		}
		Comparator<WikiPriceClient.WikiItemPrice> comparator;
		switch (sortField.getSelectedIndex())
		{
			case 1:
				comparator = Comparator.comparingDouble(item -> item.netRoi);
				break;
			case 2:
				comparator = Comparator.comparingLong(item -> item.volume5m);
				break;
			default:
				comparator = Comparator.comparingLong(item -> item.netProfit);
		}
		visible.sort(comparator.reversed());

		rows.removeAll();
		int count = Math.min(MAX_ROWS, visible.size());
		for (int i = 0; i < count; i++)
		{
			rows.add(buildRow(visible.get(i)));
		}
		if (count == 0)
		{
			rows.add(PluginUi.hint(latestItems.isEmpty()
				? "Waiting for Wiki price data..."
				: "No positive after-tax margins match this filter."));
		}
		else if (visible.size() > MAX_ROWS)
		{
			rows.add(PluginUi.hint("Showing top " + MAX_ROWS + " of " + visible.size() + " matching items."));
		}
		rows.revalidate();
		rows.repaint();
	}

	private JPanel buildRow(WikiPriceClient.WikiItemPrice item)
	{
		JPanel row = new JPanel(new BorderLayout(PluginUi.SPACING_SM, 0));
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		row.setBorder(javax.swing.BorderFactory.createEmptyBorder(
			PluginUi.SPACING_SM, PluginUi.SPACING_SM, PluginUi.SPACING_SM, PluginUi.SPACING_SM));

		JLabel icon = new JLabel();
		icon.setPreferredSize(new java.awt.Dimension(32, 30));
		icon.setHorizontalAlignment(JLabel.CENTER);
		itemManager.getImage(item.id).addTo(icon);

		JPanel details = new JPanel();
		details.setLayout(new BoxLayout(details, BoxLayout.Y_AXIS));
		details.setOpaque(false);
		JLabel name = PluginUi.truncatedLabel(item.name, 24);
		name.setForeground(Color.WHITE);
		name.setFont(FontManager.getRunescapeSmallFont());
		name.setToolTipText(item.name + " (ID " + item.id + ")");

		JLabel prices = new JLabel("<html>Buy " + MarketFormat.gp(item.buyPrice)
			+ " · Sell " + MarketFormat.gp(item.sellPrice)
			+ " · Net <font color='#8fce8a'>" + MarketFormat.signedGp(item.netProfit) + "</font></html>");
		prices.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		prices.setFont(FontManager.getRunescapeSmallFont());
		JLabel stats = new JLabel(MarketFormat.percent(item.netRoi) + " ROI · "
			+ MarketFormat.gp(item.volume5m) + " traded / 5m"
			+ (item.members ? " · Members" : ""));
		stats.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		stats.setFont(FontManager.getRunescapeSmallFont());
		details.add(name);
		details.add(prices);
		details.add(stats);

		row.add(icon, BorderLayout.WEST);
		row.add(details, BorderLayout.CENTER);
		row.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
		row.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseEntered(MouseEvent e)
			{
				row.setBackground(ColorScheme.DARK_GRAY_HOVER_COLOR);
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
			}
		});
		return row;
	}
}
