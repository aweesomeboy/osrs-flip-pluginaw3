package com.osrsflipfinder.runelite;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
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
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;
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
	private static final String[] SORTS = {"Net / item", "Net ROI", "5m volume", "Profit at limit"};
	private static final String[] REFRESH_INTERVALS = {"1 minute", "5 minutes", "15 minutes", "Manual"};

	private final WikiPriceClient priceClient;
	private final ItemManager itemManager;
	private final ScheduledExecutorService executorService;
	private final JTextField searchField = PluginUi.textField("");
	private final JComboBox<String> sortField = new JComboBox<>(SORTS);
	private final JComboBox<String> refreshInterval = new JComboBox<>(REFRESH_INTERVALS);
	private final JComboBox<String> membersFilter = new JComboBox<>(new String[]{"All items", "Members only", "Free to play"});
	private final JTextField minBuyPrice = numericField(false);
	private final JTextField maxBuyPrice = numericField(false);
	private final JTextField minSellPrice = numericField(false);
	private final JTextField maxSellPrice = numericField(false);
	private final JTextField minNetProfit = numericField(false);
	private final JTextField minNetRoi = numericField(true);
	private final JTextField minVolume5m = numericField(false);
	private final JTextField minLimitProfit = numericField(false);
	private final JCheckBox positiveOnly = PluginUi.checkBox("Positive profit only", true);
	private final JCheckBox knownBuyLimitOnly = PluginUi.checkBox("Known buy limit only", false);
	private final JCheckBox ascendingOrder = PluginUi.checkBox("Ascending order", false);
	private final JLabel statusLabel = PluginUi.caption("Loading Wiki prices...");
	private final JLabel filterStatus = PluginUi.hint(" ");
	private final JPanel rows = PluginUi.listContainer();
	private volatile List<WikiPriceClient.WikiItemPrice> latestItems = new ArrayList<>();
	private volatile long updatedAtMs;
	private final AtomicBoolean fetchInProgress = new AtomicBoolean();
	private ScheduledFuture<?> refreshTask;
	private boolean started;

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
		JButton resetButton = PluginUi.secondaryButton("Reset filters");
		resetButton.addActionListener(e -> resetFilters());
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
		membersFilter.addActionListener(e -> render());
		positiveOnly.addActionListener(e -> render());
		knownBuyLimitOnly.addActionListener(e -> render());
		ascendingOrder.addActionListener(e -> render());
		refreshInterval.addActionListener(e -> scheduleRefresh());
		addFilterListeners(
			minBuyPrice, maxBuyPrice, minSellPrice, maxSellPrice,
			minNetProfit, minNetRoi, minVolume5m, minLimitProfit
		);

		add(PluginUi.header("OSRS Flips", "Standalone Wiki-powered market data", null));
		add(intro);
		add(PluginUi.gap(PluginUi.SPACING_SM));
		add(PluginUi.labeledField("Search items", searchField));
		add(PluginUi.labeledField("Sort by", sortField));
		add(PluginUi.labeledField("Auto-refresh", refreshInterval));
		PluginUi.fullWidth(refreshButton);
		add(refreshButton);
		add(advancedFilters(resetButton));
		add(statusLabel);
		add(filterStatus);
		add(PluginUi.gap(PluginUi.SPACING_SM));
		add(rows);
		SidebarContentPanel.lockWidth(this);
	}

	void start()
	{
		started = true;
		refresh();
		scheduleRefresh();
	}

	void shutdown()
	{
		started = false;
		if (refreshTask != null)
		{
			refreshTask.cancel(false);
			refreshTask = null;
		}
	}

	private JPanel advancedFilters(JButton resetButton)
	{
		JPanel body = new SidebarContentPanel();
		body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
		body.setBackground(ColorScheme.DARK_GRAY_COLOR);
		body.add(PluginUi.labeledField("Members", membersFilter));
		body.add(PluginUi.labeledField("Buy price min (GP)", minBuyPrice));
		body.add(PluginUi.labeledField("Buy price max (GP)", maxBuyPrice));
		body.add(PluginUi.labeledField("Sell price min (GP)", minSellPrice));
		body.add(PluginUi.labeledField("Sell price max (GP)", maxSellPrice));
		body.add(PluginUi.labeledField("Min net profit / item", minNetProfit));
		body.add(PluginUi.labeledField("Min net ROI (%)", minNetRoi));
		body.add(PluginUi.labeledField("Min 5m volume (items)", minVolume5m));
		body.add(PluginUi.labeledField("Min profit at buy limit", minLimitProfit));
		body.add(PluginUi.indented(positiveOnly));
		body.add(PluginUi.indented(knownBuyLimitOnly));
		body.add(PluginUi.indented(ascendingOrder));
		PluginUi.fullWidth(resetButton);
		body.add(resetButton);
		SidebarContentPanel.lockWidth(body);

		PluginUi.CollapsibleSection section = PluginUi.collapsibleSection("Filters", body, false);
		return section.wrapper();
	}

	private void addFilterListeners(JTextField... fields)
	{
		DocumentListener listener = new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent e) { render(); }
			@Override
			public void removeUpdate(DocumentEvent e) { render(); }
			@Override
			public void changedUpdate(DocumentEvent e) { render(); }
		};
		for (JTextField field : fields)
		{
			field.getDocument().addDocumentListener(listener);
		}
	}

	private void resetFilters()
	{
		searchField.setText("");
		sortField.setSelectedIndex(0);
		membersFilter.setSelectedIndex(0);
		minBuyPrice.setText("");
		maxBuyPrice.setText("");
		minSellPrice.setText("");
		maxSellPrice.setText("");
		minNetProfit.setText("");
		minNetRoi.setText("");
		minVolume5m.setText("");
		minLimitProfit.setText("");
		positiveOnly.setSelected(true);
		knownBuyLimitOnly.setSelected(false);
		ascendingOrder.setSelected(false);
		render();
	}

	private void scheduleRefresh()
	{
		if (refreshTask != null)
		{
			refreshTask.cancel(false);
			refreshTask = null;
		}
		if (!started)
		{
			return;
		}

		long intervalSeconds;
		switch (refreshInterval.getSelectedIndex())
		{
			case 1:
				intervalSeconds = TimeUnit.MINUTES.toSeconds(5);
				break;
			case 2:
				intervalSeconds = TimeUnit.MINUTES.toSeconds(15);
				break;
			case 3:
				return;
			default:
				intervalSeconds = REFRESH_INTERVAL_SECONDS;
				break;
		}
		refreshTask = executorService.scheduleWithFixedDelay(
			this::refresh,
			intervalSeconds,
			intervalSeconds,
			TimeUnit.SECONDS
		);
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
		WikiMarketFilters.Criteria criteria = readCriteria();
		String validationError = validateCriteria(criteria);
		PluginUi.setMultilineCaption(filterStatus, validationError == null ? " " : validationError);
		List<WikiPriceClient.WikiItemPrice> visible = validationError == null
			? WikiMarketFilters.filterAndSort(latestItems, criteria)
			: List.of();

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
				: validationError == null ? "No items match these filters." : "Fix the filter values to see results."));
		}
		else if (visible.size() > MAX_ROWS)
		{
			rows.add(PluginUi.hint("Showing top " + MAX_ROWS + " of " + visible.size() + " matching items."));
		}
		rows.revalidate();
		rows.repaint();
	}

	private WikiMarketFilters.Criteria readCriteria()
	{
		WikiMarketFilters.Criteria criteria = new WikiMarketFilters.Criteria();
		criteria.query = searchField.getText();
		criteria.members = membersFilter.getSelectedIndex() == 1
			? WikiMarketFilters.Members.MEMBERS
			: membersFilter.getSelectedIndex() == 2 ? WikiMarketFilters.Members.FREE : WikiMarketFilters.Members.ALL;
		switch (sortField.getSelectedIndex())
		{
			case 1:
				criteria.sortBy = WikiMarketFilters.SortBy.ROI;
				break;
			case 2:
				criteria.sortBy = WikiMarketFilters.SortBy.VOLUME;
				break;
			case 3:
				criteria.sortBy = WikiMarketFilters.SortBy.LIMIT_PROFIT;
				break;
			default:
				criteria.sortBy = WikiMarketFilters.SortBy.NET_PROFIT;
				break;
		}
		criteria.minBuyPrice = parseLong(minBuyPrice);
		criteria.maxBuyPrice = parseLong(maxBuyPrice);
		criteria.minSellPrice = parseLong(minSellPrice);
		criteria.maxSellPrice = parseLong(maxSellPrice);
		criteria.minNetProfit = parseLong(minNetProfit);
		criteria.minNetRoi = parseDouble(minNetRoi);
		criteria.minVolume5m = parseLong(minVolume5m);
		criteria.minLimitProfit = parseLong(minLimitProfit);
		criteria.positiveOnly = positiveOnly.isSelected();
		criteria.knownBuyLimitOnly = knownBuyLimitOnly.isSelected();
		criteria.descending = !ascendingOrder.isSelected();
		return criteria;
	}

	private String validateCriteria(WikiMarketFilters.Criteria criteria)
	{
		if (!validLong(minBuyPrice) || !validLong(maxBuyPrice) || !validLong(minSellPrice)
			|| !validLong(maxSellPrice) || !validLong(minNetProfit) || !validDouble(minNetRoi)
			|| !validLong(minVolume5m) || !validLong(minLimitProfit))
		{
			return "Use non-negative numbers for filter values.";
		}
		if (criteria.minBuyPrice != null && criteria.maxBuyPrice != null
			&& criteria.minBuyPrice > criteria.maxBuyPrice)
		{
			return "Minimum buy price cannot exceed maximum buy price.";
		}
		if (criteria.minSellPrice != null && criteria.maxSellPrice != null
			&& criteria.minSellPrice > criteria.maxSellPrice)
		{
			return "Minimum sell price cannot exceed maximum sell price.";
		}
		if (criteria.minNetRoi != null && criteria.minNetRoi < 0)
		{
			return "Minimum ROI must be non-negative.";
		}
		return null;
	}

	private static JTextField numericField(boolean decimal)
	{
		JTextField field = PluginUi.textField("");
		((AbstractDocument) field.getDocument()).setDocumentFilter(new NumericDocumentFilter(decimal));
		return field;
	}

	private static Long parseLong(JTextField field)
	{
		String value = field.getText().trim();
		if (value.isEmpty())
		{
			return null;
		}
		try
		{
			return Long.parseLong(value);
		}
		catch (NumberFormatException ex)
		{
			return null;
		}
	}

	private static Double parseDouble(JTextField field)
	{
		String value = field.getText().trim();
		if (value.isEmpty())
		{
			return null;
		}
		try
		{
			return Double.parseDouble(value);
		}
		catch (NumberFormatException ex)
		{
			return null;
		}
	}

	private static boolean validLong(JTextField field)
	{
		return field.getText().isEmpty() || parseLong(field) != null;
	}

	private static boolean validDouble(JTextField field)
	{
		Double value = parseDouble(field);
		return field.getText().isEmpty() || value != null && Double.isFinite(value);
	}

	private static final class NumericDocumentFilter extends DocumentFilter
	{
		private final boolean decimal;

		private NumericDocumentFilter(boolean decimal)
		{
			this.decimal = decimal;
		}

		@Override
		public void insertString(FilterBypass fb, int offset, String string, AttributeSet attr)
			throws BadLocationException
		{
			replace(fb, offset, 0, string, attr);
		}

		@Override
		public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs)
			throws BadLocationException
		{
			String current = fb.getDocument().getText(0, fb.getDocument().getLength());
			String replacement = text == null ? "" : text;
			String updated = current.substring(0, offset) + replacement + current.substring(offset + length);
			if (updated.isEmpty() || updated.matches(decimal ? "\\d*(\\.\\d*)?" : "\\d*"))
			{
				fb.replace(offset, length, replacement, attrs);
			}
		}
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
			+ " · Net <font color='" + (item.netProfit >= 0 ? "#8fce8a" : "#e06c75") + "'>"
			+ MarketFormat.signedGp(item.netProfit) + "</font></html>");
		prices.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		prices.setFont(FontManager.getRunescapeSmallFont());
		JLabel stats = new JLabel(MarketFormat.percent(item.netRoi) + " ROI · "
			+ String.format("%,d", item.volume5m) + " traded / 5m"
			+ (item.members ? " · Members" : " · F2P")
			+ (item.buyLimit != null && item.buyLimit > 0
				? " · Limit " + item.buyLimit + " · " + MarketFormat.signedGp(item.maxNetProfit) + " at limit"
				: " · Limit unknown"));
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
