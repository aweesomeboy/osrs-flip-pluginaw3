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
import net.runelite.client.util.LinkBrowser;

/** Local market browser backed only by the public OSRS Wiki prices API. */
@Slf4j
public class WikiMarketPanel extends PluginPanel
{
	private static final long REFRESH_INTERVAL_SECONDS = 60L;
	private static final int MAX_ROWS = 150;
	private static final String[] SORTS = {
		"Net / item", "Net ROI", "Window volume", "Profit at limit",
		"Buy price", "Sell price", "Capital required", "Price freshness"
	};
	private static final String[] REFRESH_INTERVALS = {"1 minute", "5 minutes", "15 minutes", "Manual"};

	private final WikiPriceClient priceClient;
	private final ItemManager itemManager;
	private final ScheduledExecutorService executorService;
	private final JPanel content = new SidebarContentPanel();
	private final JTextField searchField = PluginUi.textField("");
	private final JComboBox<String> sortField = new JComboBox<>(SORTS);
	private final JComboBox<WikiPriceClient.Timeframe> priceTimeframe =
		new JComboBox<>(WikiPriceClient.Timeframe.values());
	private final JComboBox<String> refreshInterval = new JComboBox<>(REFRESH_INTERVALS);
	private final JComboBox<String> membersFilter = new JComboBox<>(new String[]{"All items", "Members only", "Free to play"});
	private final JTextField minBuyPrice = numericField(false, false);
	private final JTextField maxBuyPrice = numericField(false, false);
	private final JTextField minSellPrice = numericField(false, false);
	private final JTextField maxSellPrice = numericField(false, false);
	private final JTextField minNetProfit = numericField(false, true);
	private final JTextField maxNetProfit = numericField(false, true);
	private final JTextField minNetRoi = numericField(true, true);
	private final JTextField maxNetRoi = numericField(true, true);
	private final JTextField minVolume = numericField(false, false);
	private final JTextField maxVolume = numericField(false, false);
	private final JTextField minHighPriceVolume = numericField(false, false);
	private final JTextField minLowPriceVolume = numericField(false, false);
	private final JTextField minBuyLimit = numericField(false, false);
	private final JTextField maxBuyLimit = numericField(false, false);
	private final JTextField minLimitProfit = numericField(false, true);
	private final JTextField maxLimitProfit = numericField(false, true);
	private final JTextField maxCapitalAtLimit = numericField(false, false);
	private final JTextField maxPriceAgeMinutes = numericField(false, false);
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
		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
		content.setBackground(ColorScheme.DARK_GRAY_COLOR);
		content.setBorder(PluginUi.pageInsets());
		add(content, BorderLayout.NORTH);

		JLabel intro = PluginUi.hint("Live OSRS Wiki prices. Profit estimates may not reflect actual fills.");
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
		priceTimeframe.addActionListener(e -> render());
		membersFilter.addActionListener(e -> render());
		positiveOnly.addActionListener(e -> render());
		knownBuyLimitOnly.addActionListener(e -> render());
		ascendingOrder.addActionListener(e -> render());
		refreshInterval.addActionListener(e -> scheduleRefresh());
		addFilterListeners(
			minBuyPrice, maxBuyPrice, minSellPrice, maxSellPrice,
			minNetProfit, maxNetProfit, minNetRoi, maxNetRoi,
			minVolume, maxVolume, minHighPriceVolume, minLowPriceVolume,
			minBuyLimit, maxBuyLimit, minLimitProfit, maxLimitProfit,
			maxCapitalAtLimit, maxPriceAgeMinutes
		);

		content.add(PluginUi.header("Wiki Market", "Local market estimates from OSRS Wiki", null));
		content.add(intro);
		content.add(PluginUi.gap(PluginUi.SPACING_SM));
		content.add(PluginUi.labeledField("Search items", searchField));
		content.add(PluginUi.labeledField("Price window", priceTimeframe));
		content.add(PluginUi.labeledField("Sort by", sortField));
		content.add(PluginUi.labeledField("Auto-refresh", refreshInterval));
		PluginUi.fullWidth(refreshButton);
		content.add(refreshButton);
		content.add(advancedFilters(resetButton));
		content.add(statusLabel);
		content.add(filterStatus);
		content.add(PluginUi.gap(PluginUi.SPACING_SM));
		content.add(rows);
		SidebarContentPanel.lockWidth(content);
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
		body.add(PluginUi.labeledField("Max net profit / item", maxNetProfit));
		body.add(PluginUi.labeledField("Min net ROI (%)", minNetRoi));
		body.add(PluginUi.labeledField("Max net ROI (%)", maxNetRoi));
		body.add(PluginUi.labeledField("Min volume (selected window)", minVolume));
		body.add(PluginUi.labeledField("Max volume (selected window)", maxVolume));
		body.add(PluginUi.labeledField("Min high-price volume (window)", minHighPriceVolume));
		body.add(PluginUi.labeledField("Min low-price volume (window)", minLowPriceVolume));
		body.add(PluginUi.labeledField("Min buy limit", minBuyLimit));
		body.add(PluginUi.labeledField("Max buy limit", maxBuyLimit));
		body.add(PluginUi.labeledField("Min profit at buy limit", minLimitProfit));
		body.add(PluginUi.labeledField("Max profit at buy limit", maxLimitProfit));
		body.add(PluginUi.labeledField("Max buy-limit capital (GP)", maxCapitalAtLimit));
		body.add(PluginUi.labeledField("Max price age (minutes)", maxPriceAgeMinutes));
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
		priceTimeframe.setSelectedIndex(0);
		membersFilter.setSelectedIndex(0);
		minBuyPrice.setText("");
		maxBuyPrice.setText("");
		minSellPrice.setText("");
		maxSellPrice.setText("");
		minNetProfit.setText("");
		maxNetProfit.setText("");
		minNetRoi.setText("");
		maxNetRoi.setText("");
		minVolume.setText("");
		maxVolume.setText("");
		minHighPriceVolume.setText("");
		minLowPriceVolume.setText("");
		minBuyLimit.setText("");
		maxBuyLimit.setText("");
		minLimitProfit.setText("");
		maxLimitProfit.setText("");
		maxCapitalAtLimit.setText("");
		maxPriceAgeMinutes.setText("");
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
					String status = "Wiki prices updated " + MarketFormat.updatedClock(updatedAtMs)
						+ " · " + latestItems.size() + " items";
					if (!snapshot.warnings.isEmpty())
					{
						status += " · Some history unavailable";
						statusLabel.setToolTipText(String.join("; ", snapshot.warnings));
					}
					else
					{
						statusLabel.setToolTipText(null);
					}
					statusLabel.setText(status);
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
			? WikiMarketFilters.filterAndSort(latestItems, criteria, System.currentTimeMillis())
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
		criteria.timeframe = (WikiPriceClient.Timeframe) priceTimeframe.getSelectedItem();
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
			case 4:
				criteria.sortBy = WikiMarketFilters.SortBy.BUY_PRICE;
				break;
			case 5:
				criteria.sortBy = WikiMarketFilters.SortBy.SELL_PRICE;
				break;
			case 6:
				criteria.sortBy = WikiMarketFilters.SortBy.CAPITAL;
				break;
			case 7:
				criteria.sortBy = WikiMarketFilters.SortBy.PRICE_AGE;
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
		criteria.maxNetProfit = parseLong(maxNetProfit);
		criteria.minNetRoi = parseDouble(minNetRoi);
		criteria.maxNetRoi = parseDouble(maxNetRoi);
		criteria.minVolume = parseLong(minVolume);
		criteria.maxVolume = parseLong(maxVolume);
		criteria.minHighPriceVolume = parseLong(minHighPriceVolume);
		criteria.minLowPriceVolume = parseLong(minLowPriceVolume);
		criteria.minBuyLimit = parseLong(minBuyLimit);
		criteria.maxBuyLimit = parseLong(maxBuyLimit);
		criteria.minLimitProfit = parseLong(minLimitProfit);
		criteria.maxLimitProfit = parseLong(maxLimitProfit);
		criteria.maxCapitalAtLimit = parseLong(maxCapitalAtLimit);
		criteria.maxPriceAgeMinutes = parseLong(maxPriceAgeMinutes);
		criteria.positiveOnly = positiveOnly.isSelected();
		criteria.knownBuyLimitOnly = knownBuyLimitOnly.isSelected();
		criteria.descending = !ascendingOrder.isSelected();
		return criteria;
	}

	private String validateCriteria(WikiMarketFilters.Criteria criteria)
	{
		if (!validLong(minBuyPrice) || !validLong(maxBuyPrice) || !validLong(minSellPrice)
			|| !validLong(maxSellPrice) || !validLong(minNetProfit) || !validLong(maxNetProfit)
			|| !validDouble(minNetRoi) || !validDouble(maxNetRoi)
			|| !validLong(minVolume) || !validLong(maxVolume) || !validLong(minHighPriceVolume)
			|| !validLong(minLowPriceVolume) || !validLong(minBuyLimit) || !validLong(maxBuyLimit)
			|| !validLong(minLimitProfit) || !validLong(maxLimitProfit)
			|| !validLong(maxCapitalAtLimit) || !validLong(maxPriceAgeMinutes))
		{
			return "Enter valid numbers for the filter values.";
		}
		String rangeError = rangeError("buy price", criteria.minBuyPrice, criteria.maxBuyPrice);
		if (rangeError != null)
		{
			return rangeError;
		}
		rangeError = rangeError("sell price", criteria.minSellPrice, criteria.maxSellPrice);
		if (rangeError != null)
		{
			return rangeError;
		}
		rangeError = rangeError("net profit", criteria.minNetProfit, criteria.maxNetProfit);
		if (rangeError != null)
		{
			return rangeError;
		}
		rangeError = rangeError("ROI", criteria.minNetRoi, criteria.maxNetRoi);
		if (rangeError != null)
		{
			return rangeError;
		}
		rangeError = rangeError("volume", criteria.minVolume, criteria.maxVolume);
		if (rangeError != null)
		{
			return rangeError;
		}
		rangeError = rangeError("buy limit", criteria.minBuyLimit, criteria.maxBuyLimit);
		if (rangeError != null)
		{
			return rangeError;
		}
		rangeError = rangeError("limit profit", criteria.minLimitProfit, criteria.maxLimitProfit);
		if (rangeError != null)
		{
			return rangeError;
		}
		return null;
	}

	private static String rangeError(String label, Long minimum, Long maximum)
	{
		return minimum != null && maximum != null && minimum > maximum
			? "Minimum " + label + " cannot exceed maximum " + label + "."
			: null;
	}

	private static String rangeError(String label, Double minimum, Double maximum)
	{
		return minimum != null && maximum != null && minimum > maximum
			? "Minimum " + label + " cannot exceed maximum " + label + "."
			: null;
	}

	private static JTextField numericField(boolean decimal, boolean signed)
	{
		JTextField field = PluginUi.textField("");
		((AbstractDocument) field.getDocument()).setDocumentFilter(new NumericDocumentFilter(decimal, signed));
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
		private final boolean signed;

		private NumericDocumentFilter(boolean decimal, boolean signed)
		{
			this.decimal = decimal;
			this.signed = signed;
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
			String pattern = decimal ? "\\d*(\\.\\d*)?" : "\\d*";
			if (signed)
			{
				pattern = "-?" + pattern;
			}
			if (updated.isEmpty() || updated.matches(pattern))
			{
				fb.replace(offset, length, replacement, attrs);
			}
		}
	}

	private JPanel buildRow(WikiPriceClient.WikiItemPrice item)
	{
		WikiPriceClient.Timeframe timeframe = (WikiPriceClient.Timeframe) priceTimeframe.getSelectedItem();
		WikiPriceClient.PriceWindow window = item.window(timeframe);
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

		JLabel prices = new JLabel("<html>" + timeframe + " · Buy " + MarketFormat.gp(window.buyPrice)
			+ " · Sell " + MarketFormat.gp(window.sellPrice)
			+ " · Net <font color='" + (window.netProfit >= 0 ? "#8fce8a" : "#e06c75") + "'>"
			+ MarketFormat.signedGp(window.netProfit) + "</font></html>");
		prices.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		prices.setFont(FontManager.getRunescapeSmallFont());
		JLabel stats = PluginUi.wrappedCaption(MarketFormat.percent(window.netRoi) + " ROI · "
			+ String.format("%,d", window.volume()) + " items / " + timeframe
			+ (item.members ? " · Members" : " · F2P"), PluginUi.rowTextWrapWidth());
		JLabel volumeSummary = PluginUi.wrappedCaption(
			"Window volume: 5m " + formatVolume(item.fiveMinutes)
				+ " · 1h " + formatVolume(item.oneHour)
				+ " · 24h " + formatVolume(item.twentyFourHours),
			PluginUi.rowTextWrapWidth()
		);
		long ageMinutes = item.priceUpdatedAtMs > 0
			? Math.max(0L, System.currentTimeMillis() - item.priceUpdatedAtMs) / 60_000L
			: -1L;
		String limitText = item.buyLimit != null && item.buyLimit > 0
			? "Limit " + item.buyLimit + " · Profit " + MarketFormat.signedGp(window.profitAtLimit(item.buyLimit))
				+ " · Cost " + MarketFormat.gp(window.capitalAtLimit(item.buyLimit))
			: "Buy limit unavailable";
		JLabel tradeInfo = PluginUi.wrappedCaption(
			limitText + (ageMinutes >= 0 ? " · Prices " + ageMinutes + "m old" : " · Price age unknown"),
			PluginUi.rowTextWrapWidth()
		);
		details.add(name);
		details.add(prices);
		details.add(stats);
		details.add(volumeSummary);
		details.add(tradeInfo);

		row.add(icon, BorderLayout.WEST);
		row.add(details, BorderLayout.CENTER);
		row.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
		row.setToolTipText("Open this item's OSRS Wiki page");
		MouseAdapter rowListener = new MouseAdapter()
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
			@Override
			public void mouseClicked(MouseEvent e)
			{
				if (e.getButton() == MouseEvent.BUTTON1)
				{
					LinkBrowser.browse(
						"https://oldschool.runescape.wiki/w/Special:Lookup?type=item&id=" + item.id
					);
				}
			}
		};
		row.addMouseListener(rowListener);
		icon.addMouseListener(rowListener);
		details.addMouseListener(rowListener);
		name.addMouseListener(rowListener);
		prices.addMouseListener(rowListener);
		stats.addMouseListener(rowListener);
		volumeSummary.addMouseListener(rowListener);
		tradeInfo.addMouseListener(rowListener);
		return row;
	}

	private static String formatVolume(WikiPriceClient.PriceWindow window)
	{
		return window == null ? "n/a" : String.format("%,d", window.volume());
	}
}
