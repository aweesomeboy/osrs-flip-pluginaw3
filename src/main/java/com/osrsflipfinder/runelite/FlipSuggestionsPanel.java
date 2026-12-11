package com.osrsflipfinder.runelite;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.inject.Inject;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.util.SwingUtil;
import okhttp3.Call;

/** Search and filter GP Pilot suggestions across flips, alchemy, and market-flux tabs. */
@Slf4j
class FlipSuggestionsPanel extends PluginPanel
{
	private static final int DEBOUNCE_MS = 400;
	private static final int MIN_REFRESH_INTERVAL_MS = 60_000;
	private static final int RESULT_LIMIT = 50;
	private static final NumberFormat INTEGER_FORMAT = NumberFormat.getIntegerInstance(Locale.US);
	private static final String SEARCH_KEY = "flipSuggestionSearch";
	private static final String ACTIVE_TAB_KEY = "flipSuggestionActiveTab";
	private static final Preset[] VOLUME_PRESETS = {
		new Preset("Any", ""), new Preset("1k+", "1000"), new Preset("5k+", "5000"),
		new Preset("20k+", "20000"), new Preset("100k+", "100000")
	};
	private static final Preset[] ROI_PRESETS = {
		new Preset("Any", ""), new Preset(">=1%", "1"), new Preset(">=3%", "3"),
		new Preset(">=5%", "5"), new Preset(">=10%", "10")
	};
	private static final Preset[] PROFIT_PRESETS = {
		new Preset("Any", ""), new Preset(">=10k", "10000"), new Preset(">=50k", "50000"),
		new Preset(">=100k", "100000"), new Preset(">=500k", "500000")
	};
	private static final List<RangeDefinition> FLIP_RANGES = Arrays.asList(
		new RangeDefinition("price", "Price"),
		new RangeDefinition("profit", "Profit"),
		new RangeDefinition("roi", "ROI"),
		new RangeDefinition("volume", "Volume"),
		new RangeDefinition("limit", "4h limit"),
		new RangeDefinition("potential", "Profit per limit (Potential)"),
		new RangeDefinition("confidence", "Confidence"),
		new RangeDefinition("momentum", "Momentum")
	);
	private static final List<RangeDefinition> ALCH_RANGES = Arrays.asList(
		new RangeDefinition("price", "Price"),
		new RangeDefinition("profit", "Profit"),
		new RangeDefinition("roi", "ROI"),
		new RangeDefinition("hourly", "Hourly"),
		new RangeDefinition("limit", "Limit"),
		new RangeDefinition("volume", "Volume")
	);
	private static final List<RangeDefinition> FLUX_RANGES = Arrays.asList(
		new RangeDefinition("change", "Change"),
		new RangeDefinition("spike", "Spike"),
		new RangeDefinition("recentVolume", "Recent volume"),
		new RangeDefinition("volume", "Volume"),
		new RangeDefinition("confidence", "Confidence"),
		new RangeDefinition("momentum", "Momentum")
	);

	private final FlipSuggestionsClient client;
	private final FlipFinderConfig config;
	private final ConfigManager configManager;
	private final Gson gson;
	private final JPanel content = new SidebarContentPanel();
	private final JPanel tabButtons = new SidebarContentPanel();
	private final JPanel filterControls = new SidebarContentPanel();
	private final JPanel membershipButtons = new SidebarContentPanel();
	private final JPanel chipsPanel = new SidebarContentPanel();
	private final JPanel chipsShell = new SidebarContentPanel();
	private final JPanel activeFiltersHeader = new SidebarContentPanel();
	private final JPanel rows = PluginUi.listContainer();
	private final JTextField cashField = PluginUi.textField("");
	private final JTextField searchField = PluginUi.textField("");
	private final JLabel statusLabel = PluginUi.hint("Loading suggestions...");
	private final JLabel resultsLabel = PluginUi.caption("0 results");
	private final JLabel activeFiltersLabel = PluginUi.sectionTitle("Active filters");
	private final JButton resetButton = PluginUi.secondaryButton("Reset all (0)");
	private final JButton refreshButton = PluginUi.secondaryButton("Refresh");
	private PluginUi.CollapsibleSection filterSection;
	private final Map<FlipSuggestionsClient.Tab, TabSettings> tabSettings =
		new EnumMap<>(FlipSuggestionsClient.Tab.class);
	private final Map<String, RangeInputs> rangeInputs = new LinkedHashMap<>();
	private final AtomicBoolean requestInProgress = new AtomicBoolean();
	private final Timer debounceTimer;
	private volatile List<FlipSuggestionsClient.FlipSuggestion> suggestions = List.of();
	private volatile FlipSuggestionsClient.Tab resultsTab = FlipSuggestionsClient.Tab.FLIPS;
	private volatile boolean started;
	private volatile boolean refreshPending;
	private volatile Call activeCall;
	private FlipSuggestionsClient.Tab activeTab = FlipSuggestionsClient.Tab.FLIPS;
	private String expandedItemKey;
	private String membership = "all";
	private boolean buildingControls;
	private long lastFetchStartedAt;

	@Inject
	FlipSuggestionsPanel(
		FlipSuggestionsClient client,
		FlipFinderConfig config,
		ConfigManager configManager,
		Gson gson
	)
	{
		super();
		this.client = client;
		this.config = config;
		this.configManager = configManager;
		this.gson = gson;
		debounceTimer = new Timer(DEBOUNCE_MS, event -> fetchCurrent());
		debounceTimer.setRepeats(false);

		loadPersistedState();
		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
		content.setBackground(ColorScheme.DARK_GRAY_COLOR);
		content.setBorder(PluginUi.pageInsets());
		add(content, BorderLayout.NORTH);

		cashField.setText(config.flipSuggestionCashStack() > 0
			? String.valueOf(config.flipSuggestionCashStack()) : "");
		searchField.setText(orEmpty(configManager.getConfiguration(FlipFinderConfig.GROUP, SEARCH_KEY)));
		PluginUi.fullWidth(cashField);
		PluginUi.fullWidth(searchField);
		addDocumentListener(cashField, this::onSharedFieldChanged);
		addDocumentListener(searchField, this::onSharedFieldChanged);

		tabButtons.setLayout(new GridLayout(1, 3, PluginUi.SPACING_XS, 0));
		tabButtons.setBackground(ColorScheme.DARK_GRAY_COLOR);
		PluginUi.fullWidth(tabButtons);
		buildTabButtons();

		membershipButtons.setLayout(new GridLayout(1, 3, 0, 0));
		membershipButtons.setBackground(ColorScheme.DARK_GRAY_COLOR);
		SidebarContentPanel.lockWidthFixed(membershipButtons, 25);
		buildMembershipButtons();

		filterControls.setLayout(new BoxLayout(filterControls, BoxLayout.Y_AXIS));
		filterControls.setBackground(ColorScheme.DARK_GRAY_COLOR);
		buildTabControls();
		filterSection = PluginUi.collapsibleSection("Filters", PluginUi.formCard(filterControls), false);

		chipsShell.setLayout(new BorderLayout());
		chipsShell.setBackground(ColorScheme.DARK_GRAY_COLOR);
		chipsShell.setBorder(BorderFactory.createEmptyBorder(0, 0, PluginUi.SPACING_SM, 0));
		chipsPanel.setLayout(new FlowLayout(FlowLayout.LEFT, PluginUi.SPACING_XS, PluginUi.SPACING_XS));
		chipsPanel.setBackground(ColorScheme.DARK_GRAY_COLOR);
		chipsShell.add(chipsPanel, BorderLayout.CENTER);
		SidebarContentPanel.lockWidth(chipsPanel);
		SidebarContentPanel.lockWidth(chipsShell);

		activeFiltersHeader.setLayout(new BorderLayout(PluginUi.SPACING_SM, 0));
		activeFiltersHeader.setBackground(ColorScheme.DARK_GRAY_COLOR);
		activeFiltersHeader.add(activeFiltersLabel, BorderLayout.WEST);
		activeFiltersHeader.add(resetButton, BorderLayout.EAST);
		SidebarContentPanel.lockWidth(activeFiltersHeader);

		resetButton.setText("Reset all (0)");
		Dimension resetSize = new Dimension(88, resetButton.getPreferredSize().height);
		resetButton.setMinimumSize(resetSize);
		resetButton.setPreferredSize(resetSize);
		resetButton.setMaximumSize(resetButton.getPreferredSize());
		resetButton.addActionListener(event -> resetAll());
		refreshButton.addActionListener(event -> queueFetch(0));
		refreshButton.setToolTipText("Refresh results");
		JPanel resultsActions = new SidebarContentPanel();
		resultsActions.setLayout(new BorderLayout(PluginUi.SPACING_SM, 0));
		resultsActions.setBackground(ColorScheme.DARK_GRAY_COLOR);
		resultsActions.add(resultsLabel, BorderLayout.CENTER);
		resultsActions.add(refreshButton, BorderLayout.EAST);
		SidebarContentPanel.lockWidth(resultsActions);

		content.add(PluginUi.header("Flip Suggestions", "Live market data from GP Pilot", null));
		content.add(PluginUi.gap(PluginUi.SPACING_XS));
		content.add(tabButtons);
		content.add(PluginUi.gap(PluginUi.SPACING_SM));
		JPanel searchAndBudget = PluginUi.verticalStack(
			PluginUi.labeledField("Cash stack", cashField),
			PluginUi.labeledField("Search items", searchField),
			PluginUi.labeledField("Membership", membershipButtons)
		);
		content.add(PluginUi.formCard(searchAndBudget));
		content.add(filterSection.wrapper());
		content.add(activeFiltersHeader);
		content.add(chipsShell);
		content.add(PluginUi.sectionHeader("Results"));
		content.add(resultsActions);
		content.add(statusLabel);
		content.add(PluginUi.gap(PluginUi.SPACING_SM));
		content.add(rows);
		SidebarContentPanel.lockWidth(content);
		updateActiveChips();
	}

	void start()
	{
		started = true;
		SwingUtilities.invokeLater(() -> queueFetch(0));
	}

	void shutdown()
	{
		started = false;
		debounceTimer.stop();
		Call call = activeCall;
		if (call != null)
		{
			call.cancel();
		}
	}

	private void loadPersistedState()
	{
		String savedTab = configManager.getConfiguration(FlipFinderConfig.GROUP, ACTIVE_TAB_KEY);
		if (savedTab != null)
		{
			for (FlipSuggestionsClient.Tab tab : FlipSuggestionsClient.Tab.values())
			{
				if (tab.endpoint.equalsIgnoreCase(savedTab))
				{
					activeTab = tab;
					break;
				}
			}
		}

		for (FlipSuggestionsClient.Tab tab : FlipSuggestionsClient.Tab.values())
		{
			TabSettings defaults = defaultSettings(tab);
			String raw = configManager.getConfiguration(FlipFinderConfig.GROUP, settingsKey(tab));
			if (raw != null && !raw.trim().isEmpty())
			{
				try
				{
					TabSettings stored = gson.fromJson(raw, TabSettings.class);
					if (stored != null)
					{
						defaults = stored;
					}
				}
				catch (JsonParseException exception)
				{
					log.warn("Ignoring invalid saved {} suggestion filters", tab.endpoint, exception);
				}
			}
			sanitizeSettings(tab, defaults);
			tabSettings.put(tab, defaults);
		}
		membership = normalize(config.flipSuggestionMembership(), "all", "p2p", "f2p", "all");
	}

	private TabSettings defaultSettings(FlipSuggestionsClient.Tab tab)
	{
		TabSettings settings = emptySettings(tab);
		if (tab != FlipSuggestionsClient.Tab.FLUX)
		{
			seedLegacyRange(settings, "volume", config.flipSuggestionMinVolume(), VOLUME_PRESETS);
			seedLegacyRange(settings, "roi", config.flipSuggestionMinRoi(), ROI_PRESETS);
			seedLegacyRange(settings, "profit", config.flipSuggestionMinProfit(), PROFIT_PRESETS);
		}
		if (tab == FlipSuggestionsClient.Tab.FLIPS)
		{
			settings.option = normalize(config.flipSuggestionRisk(),
				"conservative", "balanced", "aggressive", "balanced");
		}
		return settings;
	}

	private static TabSettings emptySettings(FlipSuggestionsClient.Tab tab)
	{
		TabSettings settings = new TabSettings();
		settings.sort = defaultSort(tab);
		settings.option = defaultOption(tab);
		return settings;
	}

	private static void seedLegacyRange(TabSettings settings, String key, int value, Preset[] presets)
	{
		if (value <= 0)
		{
			return;
		}
		String preset = presetFor(value, presets);
		if (preset.isEmpty())
		{
			settings.minValues.put(key, String.valueOf(value));
		}
		else if (key.equals("volume"))
		{
			settings.volumePreset = preset;
		}
		else if (key.equals("roi"))
		{
			settings.roiPreset = preset;
		}
		else
		{
			settings.profitPreset = preset;
		}
	}

	private void sanitizeSettings(FlipSuggestionsClient.Tab tab, TabSettings settings)
	{
		if (settings.minValues == null)
		{
			settings.minValues = new LinkedHashMap<>();
		}
		if (settings.maxValues == null)
		{
			settings.maxValues = new LinkedHashMap<>();
		}
		if (settings.volumePreset == null || !isPreset(settings.volumePreset, VOLUME_PRESETS))
		{
			settings.volumePreset = "";
		}
		if (tab != FlipSuggestionsClient.Tab.FLUX)
		{
			if (settings.roiPreset == null || !isPreset(settings.roiPreset, ROI_PRESETS))
			{
				settings.roiPreset = "";
			}
			if (settings.profitPreset == null || !isPreset(settings.profitPreset, PROFIT_PRESETS))
			{
				settings.profitPreset = "";
			}
		}
		else
		{
			settings.roiPreset = "";
			settings.profitPreset = "";
			settings.profitable = false;
		}
		if (settings.sort == null || !sortValues(tab).contains(settings.sort))
		{
			settings.sort = defaultSort(tab);
		}
		if (tab == FlipSuggestionsClient.Tab.FLIPS)
		{
			settings.option = normalize(settings.option, "conservative", "balanced", "aggressive", "balanced");
		}
		else if (tab == FlipSuggestionsClient.Tab.ALCH)
		{
			settings.option = normalize(settings.option, "instant", "patient", "", "instant");
		}
		else
		{
			settings.option = normalize(settings.option, "all", "dump", "pump", "all");
		}
	}

	private void buildTabButtons()
	{
		ButtonGroup group = new ButtonGroup();
		for (FlipSuggestionsClient.Tab tab : FlipSuggestionsClient.Tab.values())
		{
			JToggleButton button = new JToggleButton(tab.label);
			styleToggle(button, tab == activeTab);
			button.setSelected(tab == activeTab);
			button.addActionListener(event ->
			{
				if (activeTab != tab)
				{
					activeTab = tab;
					expandedItemKey = null;
					configManager.setConfiguration(FlipFinderConfig.GROUP, ACTIVE_TAB_KEY, tab.endpoint);
					updateTabButtonStyles();
					buildTabControls();
					updateActiveChips();
					queueFetch(DEBOUNCE_MS);
				}
			});
			group.add(button);
			tabButtons.add(button);
		}
	}

	private void updateTabButtonStyles()
	{
		for (java.awt.Component component : tabButtons.getComponents())
		{
			if (component instanceof JToggleButton)
			{
				JToggleButton button = (JToggleButton) component;
				styleToggle(button, button.isSelected());
			}
		}
	}

	private JPanel buildMembershipButtons()
	{
		membershipButtons.removeAll();
		ButtonGroup group = new ButtonGroup();
		addMembershipButton(group, "All", "all");
		addMembershipButton(group, "Members", "p2p");
		addMembershipButton(group, "F2P", "f2p");
		membershipButtons.revalidate();
		membershipButtons.repaint();
		return membershipButtons;
	}

	private void addMembershipButton(ButtonGroup group, String label, String value)
	{
		JToggleButton button = new JToggleButton(label);
		styleToggle(button, membership.equals(value));
		button.setSelected(membership.equals(value));
		button.addActionListener(event ->
		{
			membership = value;
			configManager.setConfiguration(FlipFinderConfig.GROUP, "flipSuggestionMembership", value);
			buildMembershipButtons();
			updateActiveChips();
			queueFetch(DEBOUNCE_MS);
		});
		group.add(button);
		membershipButtons.add(button);
	}

	private void buildTabControls()
	{
		buildingControls = true;
		filterControls.removeAll();
		rangeInputs.clear();
		TabSettings settings = tabSettings.get(activeTab);

		if (activeTab != FlipSuggestionsClient.Tab.FLUX)
		{
			JCheckBox profitable = PluginUi.checkBox("Profitable only", settings.profitable);
			profitable.addActionListener(event ->
			{
				settings.profitable = profitable.isSelected();
				onTabSettingsChanged();
			});
			filterControls.add(PluginUi.indented(profitable));
		}

		filterControls.add(presetRow("Daily volume", VOLUME_PRESETS, settings.volumePreset,
			value -> settings.volumePreset = value));
		if (activeTab != FlipSuggestionsClient.Tab.FLUX)
		{
			filterControls.add(presetRow("Min ROI", ROI_PRESETS, settings.roiPreset,
				value -> settings.roiPreset = value));
			filterControls.add(presetRow("Min profit", PROFIT_PRESETS, settings.profitPreset,
				value -> settings.profitPreset = value));
		}

		OptionChoice[] options = optionChoices(activeTab);
		String optionLabel = optionLabel(activeTab);
		JComboBox<OptionChoice> optionField = new JComboBox<>(options);
		for (int i = 0; i < optionField.getItemCount(); i++)
		{
			if (optionField.getItemAt(i).value.equals(settings.option))
			{
				optionField.setSelectedIndex(i);
				break;
			}
		}
		PluginUi.styleCombo(optionField);
		filterControls.add(PluginUi.labeledField(optionLabel, optionField));
		optionField.addActionListener(event ->
		{
			if (!buildingControls && optionField.getSelectedItem() != null)
			{
				settings.option = ((OptionChoice) optionField.getSelectedItem()).value;
				onTabSettingsChanged();
			}
		});

		JComboBox<SortChoice> sortField = new JComboBox<>(sortChoices(activeTab));
		for (int i = 0; i < sortField.getItemCount(); i++)
		{
			if (sortField.getItemAt(i).value.equals(settings.sort))
			{
				sortField.setSelectedIndex(i);
				break;
			}
		}
		PluginUi.styleCombo(sortField);
		sortField.addActionListener(event ->
		{
			if (!buildingControls && sortField.getSelectedItem() != null)
			{
				settings.sort = ((SortChoice) sortField.getSelectedItem()).value;
				onTabSettingsChanged();
			}
		});

		JButton directionButton = PluginUi.secondaryButton(settings.descending ? "Descending" : "Ascending");
		directionButton.setToolTipText("Change sort direction");
		int directionWidth = 78;
		Dimension directionSize = new Dimension(directionWidth, directionButton.getPreferredSize().height);
		directionButton.setMinimumSize(directionSize);
		directionButton.setPreferredSize(directionSize);
		directionButton.setMaximumSize(directionSize);
		directionButton.addActionListener(event ->
		{
			settings.descending = !settings.descending;
			directionButton.setText(settings.descending ? "Descending" : "Ascending");
			onTabSettingsChanged();
		});
		JPanel sortRow = new SidebarContentPanel();
		sortRow.setLayout(new BorderLayout(PluginUi.SPACING_SM, 0));
		sortRow.setBackground(ColorScheme.DARK_GRAY_COLOR);
		Dimension sortSize = new Dimension(PluginUi.INNER_WIDTH - directionWidth - PluginUi.SPACING_SM,
			sortField.getPreferredSize().height);
		sortField.setMinimumSize(new Dimension(80, sortSize.height));
		sortField.setPreferredSize(sortSize);
		sortField.setMaximumSize(new Dimension(sortSize.width, Short.MAX_VALUE));
		sortRow.add(sortField, BorderLayout.CENTER);
		sortRow.add(directionButton, BorderLayout.EAST);
		SidebarContentPanel.lockWidth(sortRow);
		filterControls.add(PluginUi.labeledField("Sort", sortRow));

		JPanel advancedBody = buildAdvancedFields(settings, rangesFor(activeTab));
		filterControls.add(PluginUi.collapsibleSection("Advanced", advancedBody, false).wrapper());
		SidebarContentPanel.lockWidth(filterControls);
		buildingControls = false;
		filterControls.revalidate();
		filterControls.repaint();
	}

	private JPanel presetRow(String title, Preset[] presets, String selected, java.util.function.Consumer<String> update)
	{
		JPanel container = new SidebarContentPanel();
		container.setLayout(new BorderLayout(0, PluginUi.SPACING_XS));
		container.setBackground(ColorScheme.DARK_GRAY_COLOR);
		container.setBorder(BorderFactory.createEmptyBorder(PluginUi.SPACING_XS, 0, PluginUi.SPACING_XS, 0));
		container.add(PluginUi.fieldLabel(title), BorderLayout.NORTH);
		JPanel chips = new JPanel(new GridLayout(0, 3, PluginUi.SPACING_XS, PluginUi.SPACING_XS));
		chips.setBackground(ColorScheme.DARK_GRAY_COLOR);
		ButtonGroup group = new ButtonGroup();
		for (Preset preset : presets)
		{
			JToggleButton chip = new JToggleButton(preset.label);
			chip.setSelected(preset.value.equals(selected));
			styleChip(chip);
			group.add(chip);
			chips.add(chip);
			chip.addActionListener(event ->
			{
				update.accept(preset.value);
				saveTabSettings(activeTab);
				buildTabControls();
				updateActiveChips();
				queueFetch(DEBOUNCE_MS);
			});
		}
		container.add(chips, BorderLayout.CENTER);
		SidebarContentPanel.lockWidth(chips);
		SidebarContentPanel.lockWidth(container);
		return container;
	}

	private JPanel buildAdvancedFields(TabSettings settings, List<RangeDefinition> ranges)
	{
		JPanel body = new SidebarContentPanel();
		body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
		body.setBackground(ColorScheme.DARK_GRAY_COLOR);
		for (RangeDefinition range : ranges)
		{
			JTextField minimum = PluginUi.textField(settings.minValues.getOrDefault(range.key, ""));
			JTextField maximum = PluginUi.textField(settings.maxValues.getOrDefault(range.key, ""));
			minimum.setToolTipText("Minimum " + range.label.toLowerCase(Locale.ROOT));
			maximum.setToolTipText("Maximum " + range.label.toLowerCase(Locale.ROOT));
			JPanel row = new SidebarContentPanel();
			row.setLayout(new BorderLayout(PluginUi.SPACING_XS, 0));
			row.setBackground(ColorScheme.DARK_GRAY_COLOR);
			row.add(PluginUi.fieldLabel(range.label), BorderLayout.NORTH);
			JPanel values = new JPanel(new GridLayout(1, 2, PluginUi.SPACING_XS, 0));
			values.setBackground(ColorScheme.DARK_GRAY_COLOR);
			JPanel minCell = new JPanel(new BorderLayout(0, PluginUi.SPACING_XS));
			minCell.setBackground(ColorScheme.DARK_GRAY_COLOR);
			minCell.add(PluginUi.caption("Min"), BorderLayout.NORTH);
			minCell.add(minimum, BorderLayout.CENTER);
			JPanel maxCell = new JPanel(new BorderLayout(0, PluginUi.SPACING_XS));
			maxCell.setBackground(ColorScheme.DARK_GRAY_COLOR);
			maxCell.add(PluginUi.caption("Max"), BorderLayout.NORTH);
			maxCell.add(maximum, BorderLayout.CENTER);
			values.add(minCell);
			values.add(maxCell);
			row.add(values, BorderLayout.CENTER);
			PluginUi.fullWidth(minimum);
			PluginUi.fullWidth(maximum);
			SidebarContentPanel.lockWidth(values);
			SidebarContentPanel.lockWidth(row);
			body.add(row);
			body.add(PluginUi.gap(PluginUi.SPACING_XS));
			rangeInputs.put(range.key, new RangeInputs(minimum, maximum));
			addDocumentListener(minimum, () -> onAdvancedChanged(range.key, true, minimum.getText()));
			addDocumentListener(maximum, () -> onAdvancedChanged(range.key, false, maximum.getText()));
		}
		SidebarContentPanel.lockWidth(body);
		return body;
	}

	private void onAdvancedChanged(String key, boolean minimum, String value)
	{
		if (buildingControls)
		{
			return;
		}
		TabSettings settings = tabSettings.get(activeTab);
		Map<String, String> values = minimum ? settings.minValues : settings.maxValues;
		if (value.trim().isEmpty())
		{
			values.remove(key);
		}
		else
		{
			values.put(key, value.trim());
		}
		onTabSettingsChanged();
	}

	private void onTabSettingsChanged()
	{
		if (buildingControls)
		{
			return;
		}
		saveTabSettings(activeTab);
		updateActiveChips();
		queueFetch(DEBOUNCE_MS);
	}

	private void onSharedFieldChanged()
	{
		configManager.setConfiguration(FlipFinderConfig.GROUP, SEARCH_KEY, searchField.getText().trim());
		Long cash = parseCash(cashField.getText());
		if (cash != null)
		{
			configManager.setConfiguration(FlipFinderConfig.GROUP, "flipSuggestionCashStack", cash.intValue());
		}
		updateActiveChips();
		queueFetch(DEBOUNCE_MS);
	}

	private void queueFetch(int delayMs)
	{
		if (!started)
		{
			return;
		}
		int effectiveDelay = nextFetchDelay(delayMs, lastFetchStartedAt, System.currentTimeMillis());
		if (effectiveDelay > delayMs)
		{
			statusLabel.setText("Refresh available in " + ((effectiveDelay + 999) / 1000) + "s.");
		}
		debounceTimer.setInitialDelay(effectiveDelay);
		debounceTimer.restart();
	}

	private void fetchCurrent()
	{
		if (!started)
		{
			return;
		}
		FlipSuggestionsClient.Tab requestTab = activeTab;
		Map<String, String> parameters;
		try
		{
			parameters = buildParameters(requestTab);
		}
		catch (IllegalArgumentException exception)
		{
			statusLabel.setText(exception.getMessage());
			return;
		}
		if (!requestInProgress.compareAndSet(false, true))
		{
			refreshPending = true;
			return;
		}
		lastFetchStartedAt = System.currentTimeMillis();
		refreshPending = false;
		statusLabel.setText("Loading " + requestTab.label + "...");
		rows.removeAll();
		rows.add(PluginUi.hint("Loading results..."));
		rows.revalidate();
		rows.repaint();

		try
		{
			activeCall = client.fetch(requestTab, parameters, new FlipSuggestionsClient.Callback()
			{
				@Override
				public void onSuccess(FlipSuggestionsClient.FlipSuggestionsResponse response)
				{
					finishRequest(() ->
					{
						if (requestTab != activeTab)
						{
							queueFetch(DEBOUNCE_MS);
							return;
						}
						suggestions = response.items;
						resultsTab = requestTab;
						expandedItemKey = null;
						resultsLabel.setText((response.total == null ? response.items.size() : response.total) + " results");
						statusLabel.setText("Updated " + response.priceUpdatedAt);
						renderResults();
					});
				}

				@Override
				public void onFailure(java.io.IOException exception, int statusCode)
				{
					log.warn("Could not load GP Pilot {} suggestions", requestTab.endpoint, exception);
					finishRequest(() ->
					{
						if (requestTab != activeTab)
						{
							queueFetch(DEBOUNCE_MS);
							return;
						}
						statusLabel.setText(errorText(exception, statusCode));
					});
				}
			});
		}
		catch (RuntimeException exception)
		{
			requestInProgress.set(false);
			log.warn("Could not create GP Pilot suggestions request", exception);
			statusLabel.setText("Could not create suggestions request.");
		}
	}

	private void finishRequest(Runnable afterCurrentRequest)
	{
		SwingUtilities.invokeLater(() ->
		{
			requestInProgress.set(false);
			activeCall = null;
			if (!started)
			{
				return;
			}
			if (refreshPending)
			{
				refreshPending = false;
				queueFetch(DEBOUNCE_MS);
				return;
			}
			afterCurrentRequest.run();
		});
	}

	private static String errorText(java.io.IOException exception, int statusCode)
	{
		if (statusCode == 400 && exception.getMessage() != null)
		{
			return exception.getMessage();
		}
		if (statusCode == 502)
		{
			return "Suggestions service unavailable (HTTP 502).";
		}
		return statusCode == 0 ? "Could not connect to suggestions service."
			: "Could not load suggestions (HTTP " + statusCode + ").";
	}

	private Map<String, String> buildParameters(FlipSuggestionsClient.Tab tab)
	{
		LinkedHashMap<String, String> parameters = new LinkedHashMap<>();
		Long cash = parseCash(cashField.getText());
		if (cash == null)
		{
			throw new IllegalArgumentException("Cash stack: use values like 5m, 500k, or 1.2b.");
		}
		if (cash > 0)
		{
			parameters.put("cash", String.valueOf(cash));
		}
		String query = searchField.getText().trim();
		if (!query.isEmpty())
		{
			parameters.put("q", query);
		}
		parameters.put("membership", membership);
		parameters.put("limit", String.valueOf(RESULT_LIMIT));
		parameters.put("offset", "0");

		TabSettings settings = tabSettings.get(tab);
		putEffectiveRange(parameters, "volume", settings);
		if (tab != FlipSuggestionsClient.Tab.FLUX)
		{
			putEffectiveRange(parameters, "profit", settings);
			putEffectiveRange(parameters, "roi", settings);
			if (settings.profitable)
			{
				parameters.put("profitable", "true");
			}
		}
		switch (tab)
		{
			case FLIPS:
				parameters.put("risk", settings.option);
				break;
			case ALCH:
				parameters.put("mode", settings.option);
				break;
			case FLUX:
				parameters.put("radar", settings.option);
				break;
			default:
				throw new IllegalStateException("Unsupported suggestions tab " + tab);
		}
		parameters.put("sort", settings.sort);
		parameters.put("direction", settings.descending ? "desc" : "asc");
		for (RangeDefinition range : rangesFor(tab))
		{
			putRange(parameters, "min", range.key, effectiveMinimum(range, settings));
			putRange(parameters, "max", range.key, settings.maxValues.get(range.key));
		}
		for (RangeDefinition range : rangesFor(tab))
		{
			String minimum = parameters.get("min" + Character.toUpperCase(range.key.charAt(0)) + range.key.substring(1));
			String maximum = parameters.get("max" + Character.toUpperCase(range.key.charAt(0)) + range.key.substring(1));
			if (minimum != null && maximum != null
				&& new BigDecimal(minimum).compareTo(new BigDecimal(maximum)) > 0)
			{
				throw new IllegalArgumentException("Minimum " + range.label.toLowerCase(Locale.ROOT)
					+ " cannot exceed its maximum.");
			}
		}
		return parameters;
	}

	private void putEffectiveRange(Map<String, String> parameters, String key, TabSettings settings)
	{
		RangeInputs fields = rangeInputs.get(key);
		String advanced = fields == null ? settings.minValues.get(key) : fields.min.getText().trim();
		if (!advanced.isEmpty())
		{
			putRange(parameters, "min", key, advanced);
			return;
		}
		String preset = key.equals("volume") ? settings.volumePreset
			: key.equals("roi") ? settings.roiPreset : settings.profitPreset;
		putRange(parameters, "min", key, preset);
	}

	private String effectiveMinimum(RangeDefinition range, TabSettings settings)
	{
		RangeInputs fields = rangeInputs.get(range.key);
		String advanced = fields == null ? settings.minValues.get(range.key) : fields.min.getText().trim();
		if (advanced != null && !advanced.trim().isEmpty())
		{
			return advanced.trim();
		}
		if (range.key.equals("volume"))
		{
			return settings.volumePreset;
		}
		if (range.key.equals("roi"))
		{
			return settings.roiPreset;
		}
		if (range.key.equals("profit"))
		{
			return settings.profitPreset;
		}
		return null;
	}

	private static void putRange(Map<String, String> parameters, String prefix, String key, String rawValue)
	{
		if (rawValue == null || rawValue.trim().isEmpty())
		{
			return;
		}
		try
		{
			BigDecimal value = new BigDecimal(rawValue.trim());
			parameters.put(prefix + Character.toUpperCase(key.charAt(0)) + key.substring(1),
				value.stripTrailingZeros().toPlainString());
		}
		catch (NumberFormatException exception)
		{
			throw new IllegalArgumentException("Advanced " + key + " filters must be valid numbers.");
		}
	}

	private void renderResults()
	{
		rows.removeAll();
		for (FlipSuggestionsClient.FlipSuggestion suggestion : suggestions)
		{
			rows.add(buildRow(resultsTab, suggestion));
		}
		if (suggestions.isEmpty())
		{
			rows.add(PluginUi.hint("No results match these filters."));
		}
		rows.revalidate();
		rows.repaint();
	}

	private JPanel buildRow(FlipSuggestionsClient.Tab tab, FlipSuggestionsClient.FlipSuggestion item)
	{
		JPanel row = PluginUi.card();
		row.setLayout(new BorderLayout(0, PluginUi.SPACING_SM));
		String itemName = item.name == null ? "Unknown item" : item.name;
		JLabel name = PluginUi.wrappedBody(itemName, PluginUi.cardBodyWrapWidth(), Color.WHITE, true);
		name.setToolTipText(itemName);
		row.add(name, BorderLayout.NORTH);
		JPanel metrics = new JPanel(new GridLayout(0, 2, PluginUi.SPACING_MD, PluginUi.SPACING_SM));
		metrics.setOpaque(false);

		switch (tab)
		{
			case FLIPS:
				addMetric(metrics, "Net profit", money(item.netProfit), profitColor(item.netProfit));
				addMetric(metrics, "ROI", percent(item.roiPercent), profitColor(item.roiPercent));
				addMetric(metrics, "Buy", money(item.buyPrice), Color.WHITE);
				addMetric(metrics, "Sell", money(item.sellPrice), Color.WHITE);
				addMetric(metrics, "24h volume", number(item.volume24h), Color.WHITE);
				addMetric(metrics, "4h limit", number(item.buyLimit4h), Color.WHITE);
				break;
			case ALCH:
				addMetric(metrics, "Profit / alch", money(item.profitPerAlch), profitColor(item.profitPerAlch));
				addMetric(metrics, "ROI", percent(item.roiPercent), profitColor(item.roiPercent));
				addMetric(metrics, "Hourly", money(item.hourlyProfitEstimate), Color.WHITE);
				addMetric(metrics, "Buy", money(item.buyPrice), Color.WHITE);
				addMetric(metrics, "Alch value", money(item.alchValue), Color.WHITE);
				addMetric(metrics, "24h volume", number(item.volume24h), Color.WHITE);
				addMetric(metrics, "4h limit", number(item.buyLimit4h), Color.WHITE);
				break;
			case FLUX:
				addMetric(metrics, "Signal", item.signal, Color.WHITE);
				addMetric(metrics, "Change", percent(item.priceChangePercent), profitColor(item.priceChangePercent));
				addMetric(metrics, "Volume spike", multiplier(item.volumeSpike), Color.WHITE);
				addMetric(metrics, "Instant buy", money(item.instantBuyPrice), Color.WHITE);
				addMetric(metrics, "Instant sell", money(item.instantSellPrice), Color.WHITE);
				addMetric(metrics, "Recent vol.", number(item.volume5m), Color.WHITE);
				addMetric(metrics, "24h volume", number(item.volume24h), Color.WHITE);
				break;
			default:
				break;
		}

		boolean expanded = itemKey(tab, item).equals(expandedItemKey);
		JPanel body = new JPanel();
		body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
		body.setOpaque(false);
		body.add(metrics);
		body.add(PluginUi.gap(PluginUi.SPACING_XS));
		JLabel detailsPrompt = PluginUi.caption(expanded ? "Click to hide details" : "Click for item details");
		detailsPrompt.setForeground(PluginUi.GOLD_DIM);
		body.add(detailsPrompt);
		if (expanded)
		{
			body.add(PluginUi.gap(PluginUi.SPACING_SM));
			body.add(buildMoreDetails(tab, item));
		}
		row.add(body, BorderLayout.CENTER);
		SidebarContentPanel.lockWidth(row);
		row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		row.setToolTipText("Click to expand item details");
		MouseAdapter clickListener = new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent event)
			{
				String key = itemKey(tab, item);
				expandedItemKey = key.equals(expandedItemKey) ? null : key;
				renderResults();
			}
		};
		addClickListener(row, clickListener);
		return row;
	}

	private JPanel buildMoreDetails(FlipSuggestionsClient.Tab tab, FlipSuggestionsClient.FlipSuggestion item)
	{
		JPanel details = new JPanel();
		details.setLayout(new BoxLayout(details, BoxLayout.Y_AXIS));
		details.setOpaque(false);
		details.add(PluginUi.fieldLabel("Additional details"));
		JPanel detailGrid = new JPanel(new GridLayout(0, 2, PluginUi.SPACING_MD, PluginUi.SPACING_SM));
		detailGrid.setOpaque(false);
		switch (tab)
		{
			case FLIPS:
				addMetric(detailGrid, "Item ID", item.id, Color.WHITE);
				addMetric(detailGrid, "Membership", memberLabel(item.members), Color.WHITE);
				addMetric(detailGrid, "Margin", money(item.margin), Color.WHITE);
				addMetric(detailGrid, "GE tax", money(item.geTax), Color.WHITE);
				addMetric(detailGrid, "Profit / limit", money(item.profitPerLimit), profitColor(item.profitPerLimit));
				addMetric(detailGrid, "Affordable qty.", number(item.affordableQuantity), Color.WHITE);
				addMetric(detailGrid, "Budgeted profit", money(item.budgetedProfit), profitColor(item.budgetedProfit));
				addMetric(detailGrid, "Confidence", decimal(item.confidence), Color.WHITE);
				addMetric(detailGrid, "Momentum", percent(item.momentumPercent), profitColor(item.momentumPercent));
				break;
			case ALCH:
				addMetric(detailGrid, "Item ID", item.id, Color.WHITE);
				addMetric(detailGrid, "Membership", memberLabel(item.members), Color.WHITE);
				addMetric(detailGrid, "Total cost", money(item.totalCost), Color.WHITE);
				addMetric(detailGrid, "Confidence", decimal(item.confidence), Color.WHITE);
				addMetric(detailGrid, "Momentum", percent(item.momentumPercent), profitColor(item.momentumPercent));
				break;
			case FLUX:
				addMetric(detailGrid, "Item ID", item.id, Color.WHITE);
				addMetric(detailGrid, "Membership", memberLabel(item.members), Color.WHITE);
				addMetric(detailGrid, "Confidence", decimal(item.confidence), Color.WHITE);
				addMetric(detailGrid, "Momentum", percent(item.momentumPercent), profitColor(item.momentumPercent));
				break;
			default:
				break;
		}
		details.add(detailGrid);
		SidebarContentPanel.lockWidth(details);
		return details;
	}

	private void addClickListener(Component component, MouseAdapter listener)
	{
		component.addMouseListener(listener);
		if (component instanceof Container)
		{
			for (Component child : ((Container) component).getComponents())
			{
				addClickListener(child, listener);
			}
		}
	}

	private static String itemKey(FlipSuggestionsClient.Tab tab, FlipSuggestionsClient.FlipSuggestion item)
	{
		String identity = item.id == null || item.id.isEmpty() ? item.name : item.id;
		return tab.endpoint + ":" + (identity == null ? "" : identity);
	}

	private static void addMetric(JPanel panel, String label, String value, Color valueColor)
	{
		JPanel metric = new JPanel(new BorderLayout(0, PluginUi.SPACING_XS));
		metric.setOpaque(false);
		JLabel name = PluginUi.caption(label);
		name.setForeground(PluginUi.TEXT_HINT);
		JLabel amount = PluginUi.caption(value == null ? PluginUi.PLACEHOLDER : value);
		amount.setFont(FontManager.getRunescapeBoldFont());
		amount.setForeground(valueColor);
		metric.add(name, BorderLayout.NORTH);
		metric.add(amount, BorderLayout.CENTER);
		panel.add(metric);
	}

	private static Color profitColor(Long value)
	{
		return value == null ? Color.WHITE : value >= 0 ? PluginUi.POSITIVE : PluginUi.NEGATIVE;
	}

	private static Color profitColor(Double value)
	{
		return value == null ? Color.WHITE : value >= 0 ? PluginUi.POSITIVE : PluginUi.NEGATIVE;
	}

	private static String memberLabel(Boolean members)
	{
		return members == null ? PluginUi.PLACEHOLDER : members ? "Members" : "F2P";
	}

	private static String decimal(Double value)
	{
		return value == null ? PluginUi.PLACEHOLDER : String.format(Locale.US, "%.2f", value);
	}

	private void updateActiveChips()
	{
		List<ActiveChip> active = new ArrayList<>();
		Long cash = parseCash(cashField.getText());
		if (cash != null && cash > 0)
		{
			active.add(new ActiveChip("Cash " + INTEGER_FORMAT.format(cash), () -> cashField.setText("")));
		}
		String query = searchField.getText().trim();
		if (!query.isEmpty())
		{
			active.add(new ActiveChip("Search " + chipText(query), () -> searchField.setText("")));
		}
		if (!membership.equals("all"))
		{
			String label = membership.equals("p2p") ? "Members" : "F2P";
			active.add(new ActiveChip(label, () ->
			{
				membership = "all";
				configManager.setConfiguration(FlipFinderConfig.GROUP, "flipSuggestionMembership", membership);
				buildMembershipButtons();
			}));
		}

		TabSettings settings = tabSettings.get(activeTab);
		if (activeTab != FlipSuggestionsClient.Tab.FLUX && settings.profitable)
		{
			active.add(new ActiveChip("Profitable only", () -> settings.profitable = false));
		}
		addEffectiveChip(active, settings, "volume", "Volume");
		if (activeTab != FlipSuggestionsClient.Tab.FLUX)
		{
			addEffectiveChip(active, settings, "roi", "ROI");
			addEffectiveChip(active, settings, "profit", "Profit");
		}
		String defaultOption = defaultOption(activeTab);
		if (!settings.option.equals(defaultOption))
		{
			active.add(new ActiveChip(optionLabel(activeTab) + " " + settings.option,
				() -> settings.option = defaultOption));
		}
		for (RangeDefinition range : rangesFor(activeTab))
		{
			if (!isPresetRange(range.key))
			{
				addAdvancedChip(active, settings, range.key, "min", settings.minValues.get(range.key));
			}
			addAdvancedChip(active, settings, range.key, "max", settings.maxValues.get(range.key));
		}

		chipsPanel.removeAll();
		for (ActiveChip chip : active)
		{
			JButton button = new JButton(chip.label + " x");
			styleChip(button);
			button.setToolTipText("Remove " + chip.label);
			button.addActionListener(event ->
			{
				chip.remove.run();
				saveSharedFields();
				saveTabSettings(activeTab);
				buildTabControls();
				updateActiveChips();
				queueFetch(DEBOUNCE_MS);
			});
			chipsPanel.add(button);
		}
		resetButton.setText("Reset all (" + active.size() + ")");
		resetButton.setEnabled(!active.isEmpty());
		activeFiltersLabel.setText(active.isEmpty() ? "No active filters" : "Active filters");
		chipsShell.setVisible(!active.isEmpty());
		chipsPanel.revalidate();
		chipsPanel.repaint();
	}

	private void addEffectiveChip(List<ActiveChip> active, TabSettings settings, String key, String label)
	{
		String minimum = effectiveMinimum(new RangeDefinition(key, label), settings);
		if (minimum != null && !minimum.isEmpty())
		{
			String formatted = displayNumber(minimum);
			active.add(new ActiveChip(label + " >= " + formatted, () ->
			{
				settings.minValues.remove(key);
				if (key.equals("volume")) settings.volumePreset = "";
				if (key.equals("roi")) settings.roiPreset = "";
				if (key.equals("profit")) settings.profitPreset = "";
			}));
		}
	}

	private void addAdvancedChip(
		List<ActiveChip> active,
		TabSettings settings,
		String key,
		String side,
		String rawValue
	)
	{
		if (rawValue == null || rawValue.trim().isEmpty())
		{
			return;
		}
		String label = rangeLabel(key) + (side.equals("min") ? " >= " : " <= ") + displayNumber(rawValue);
		active.add(new ActiveChip(label, () ->
		{
			(side.equals("min") ? settings.minValues : settings.maxValues).remove(key);
		}));
	}

	private void resetAll()
	{
		cashField.setText("");
		searchField.setText("");
		membership = "all";
		configManager.setConfiguration(FlipFinderConfig.GROUP, "flipSuggestionMembership", "all");
		tabSettings.put(activeTab, emptySettings(activeTab));
		saveSharedFields();
		saveTabSettings(activeTab);
		buildMembershipButtons();
		buildTabControls();
		updateActiveChips();
		queueFetch(DEBOUNCE_MS);
	}

	private void saveSharedFields()
	{
		Long cash = parseCash(cashField.getText());
		if (cash != null)
		{
			configManager.setConfiguration(FlipFinderConfig.GROUP, "flipSuggestionCashStack", cash.intValue());
		}
		configManager.setConfiguration(FlipFinderConfig.GROUP, SEARCH_KEY, searchField.getText().trim());
		configManager.setConfiguration(FlipFinderConfig.GROUP, "flipSuggestionMembership", membership);
	}

	private void saveTabSettings(FlipSuggestionsClient.Tab tab)
	{
		configManager.setConfiguration(FlipFinderConfig.GROUP, settingsKey(tab), gson.toJson(tabSettings.get(tab)));
	}

	private static String settingsKey(FlipSuggestionsClient.Tab tab)
	{
		return "flipSuggestionFilters" + tab.endpoint;
	}

	private void addDocumentListener(JTextField field, Runnable changed)
	{
		field.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent event)
			{
				changed.run();
			}

			@Override
			public void removeUpdate(DocumentEvent event)
			{
				changed.run();
			}

			@Override
			public void changedUpdate(DocumentEvent event)
			{
				changed.run();
			}
		});
	}

	static Long parseCash(String input)
	{
		String value = input == null ? "" : input.trim().toLowerCase(Locale.ROOT).replace(",", "");
		if (value.isEmpty())
		{
			return 0L;
		}

		try
		{
			long multiplier = 1L;
			char suffix = value.charAt(value.length() - 1);
			if (suffix == 'k' || suffix == 'm' || suffix == 'b')
			{
				value = value.substring(0, value.length() - 1);
				multiplier = suffix == 'k' ? 1_000L : suffix == 'm' ? 1_000_000L : 1_000_000_000L;
			}
			BigDecimal amount = new BigDecimal(value).multiply(BigDecimal.valueOf(multiplier));
			long gp = amount.setScale(0, RoundingMode.DOWN).longValueExact();
			return gp >= 0 && gp <= Integer.MAX_VALUE ? gp : null;
		}
		catch (NumberFormatException | ArithmeticException exception)
		{
			return null;
		}
	}

	static int nextFetchDelay(int requestedDelay, long lastFetchAtMillis, long nowMillis)
	{
		if (lastFetchAtMillis <= 0)
		{
			return requestedDelay;
		}
		long elapsed = Math.max(0, nowMillis - lastFetchAtMillis);
		long remaining = Math.max(0, MIN_REFRESH_INTERVAL_MS - elapsed);
		return (int) Math.max(requestedDelay, remaining);
	}

	private static String normalize(String value, String first, String second, String third, String fallback)
	{
		if (value != null)
		{
			String normalized = value.trim().toLowerCase(Locale.ROOT);
			if (normalized.equals(first) || normalized.equals(second) || normalized.equals(third))
			{
				return normalized;
			}
		}
		return fallback;
	}

	private static String orEmpty(String value)
	{
		return value == null ? "" : value;
	}

	private static String defaultOption(FlipSuggestionsClient.Tab tab)
	{
		switch (tab)
		{
			case FLIPS:
				return "balanced";
			case ALCH:
				return "instant";
			case FLUX:
				return "all";
			default:
				throw new IllegalStateException("Unsupported tab " + tab);
		}
	}

	private static String optionLabel(FlipSuggestionsClient.Tab tab)
	{
		switch (tab)
		{
			case FLIPS:
				return "Risk";
			case ALCH:
				return "Buy mode";
			case FLUX:
				return "Radar";
			default:
				throw new IllegalStateException("Unsupported tab " + tab);
		}
	}

	private static OptionChoice[] optionChoices(FlipSuggestionsClient.Tab tab)
	{
		switch (tab)
		{
			case FLIPS:
				return new OptionChoice[]{
					new OptionChoice("Conservative", "conservative"),
					new OptionChoice("Balanced", "balanced"),
					new OptionChoice("Aggressive", "aggressive")
				};
			case ALCH:
				return new OptionChoice[]{
					new OptionChoice("Instant", "instant"),
					new OptionChoice("Patient", "patient")
				};
			case FLUX:
				return new OptionChoice[]{
					new OptionChoice("Dumps & pumps", "all"),
					new OptionChoice("Dumps only", "dump"),
					new OptionChoice("Pumps only", "pump")
				};
			default:
				throw new IllegalStateException("Unsupported tab " + tab);
		}
	}

	private static String defaultSort(FlipSuggestionsClient.Tab tab)
	{
		switch (tab)
		{
			case FLIPS:
				return "potential";
			case ALCH:
				return "alchProfit";
			case FLUX:
				return "volumeSpike";
			default:
				throw new IllegalStateException("Unsupported tab " + tab);
		}
	}

	private static List<RangeDefinition> rangesFor(FlipSuggestionsClient.Tab tab)
	{
		switch (tab)
		{
			case FLIPS:
				return FLIP_RANGES;
			case ALCH:
				return ALCH_RANGES;
			case FLUX:
				return FLUX_RANGES;
			default:
				throw new IllegalStateException("Unsupported tab " + tab);
		}
	}

	private static SortChoice[] sortChoices(FlipSuggestionsClient.Tab tab)
	{
		switch (tab)
		{
			case FLIPS:
				return choices(
					"Potential", "potential", "Profit", "profit", "ROI", "roi", "Volume", "volume",
					"Lowest price", "low", "Limit", "limit", "Confidence", "confidence",
					"Momentum", "momentum", "Name", "name");
			case ALCH:
				return choices(
					"Alch profit", "alchProfit", "Alch ROI", "alchRoi", "Hourly profit", "alchHourly",
					"Limit profit", "alchLimitProfit", "Buy price", "buyPrice", "Limit", "limit",
					"Volume", "volume", "Name", "name");
			case FLUX:
				return choices(
					"Volume spike", "volumeSpike", "Flux change", "fluxChange", "Momentum", "momentum",
					"Recent volume", "recentVolume", "Volume", "volume", "Confidence", "confidence",
					"Name", "name");
			default:
				throw new IllegalStateException("Unsupported tab " + tab);
		}
	}

	private static SortChoice[] choices(String... pairs)
	{
		SortChoice[] choices = new SortChoice[pairs.length / 2];
		for (int i = 0; i < pairs.length; i += 2)
		{
			choices[i / 2] = new SortChoice(pairs[i], pairs[i + 1]);
		}
		return choices;
	}

	private static List<String> sortValues(FlipSuggestionsClient.Tab tab)
	{
		List<String> values = new ArrayList<>();
		for (SortChoice choice : sortChoices(tab))
		{
			values.add(choice.value);
		}
		return values;
	}

	private static String presetFor(int value, Preset[] presets)
	{
		String text = String.valueOf(value);
		return isPreset(text, presets) ? text : "";
	}

	private static boolean isPreset(String value, Preset[] presets)
	{
		for (Preset preset : presets)
		{
			if (preset.value.equals(value))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean isPresetRange(String key)
	{
		return key.equals("volume") || key.equals("profit") || key.equals("roi");
	}

	private static String rangeLabel(String key)
	{
		switch (key)
		{
			case "recentVolume":
				return "Recent volume";
			case "potential":
				return "Potential";
			case "hourly":
				return "Hourly";
			case "limit":
				return "Limit";
			default:
				return Character.toUpperCase(key.charAt(0)) + key.substring(1);
		}
	}

	private static String displayNumber(String raw)
	{
		try
		{
			BigDecimal value = new BigDecimal(raw);
			if (value.scale() <= 0)
			{
				return INTEGER_FORMAT.format(value.longValueExact());
			}
			return value.stripTrailingZeros().toPlainString();
		}
		catch (NumberFormatException | ArithmeticException exception)
		{
			return raw;
		}
	}

	private static String chipText(String value)
	{
		return value.length() <= 18 ? value : value.substring(0, 15) + "...";
	}

	private static String number(Long value)
	{
		return value == null ? PluginUi.PLACEHOLDER : INTEGER_FORMAT.format(value);
	}

	private static String money(Long value)
	{
		return number(value);
	}

	private static String percent(Double value)
	{
		return value == null ? PluginUi.PLACEHOLDER : String.format(Locale.US, "%.2f%%", value);
	}

	private static String multiplier(Double value)
	{
		return value == null ? PluginUi.PLACEHOLDER : String.format(Locale.US, "%.2fx", value);
	}

	private static void styleToggle(JToggleButton button, boolean selected)
	{
		SwingUtil.removeButtonDecorations(button);
		button.setFont(FontManager.getRunescapeSmallFont());
		button.setForeground(selected ? ColorScheme.DARKER_GRAY_COLOR : ColorScheme.LIGHT_GRAY_COLOR);
		button.setBackground(selected ? PluginUi.GOLD : ColorScheme.DARKER_GRAY_COLOR);
		button.setFocusPainted(false);
		button.setBorder(BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR));
		button.setMargin(new Insets(2, 4, 2, 4));
		button.setOpaque(true);
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
	}

	private static void styleChip(JToggleButton button)
	{
		SwingUtil.removeButtonDecorations(button);
		button.setFont(FontManager.getRunescapeSmallFont());
		button.setForeground(button.isSelected() ? ColorScheme.DARKER_GRAY_COLOR : ColorScheme.LIGHT_GRAY_COLOR);
		button.setBackground(button.isSelected() ? PluginUi.GOLD : ColorScheme.DARKER_GRAY_COLOR);
		button.setFocusPainted(false);
		button.setBorder(BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR));
		button.setMargin(new Insets(2, 5, 2, 5));
		button.setOpaque(true);
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
	}

	private static void styleChip(JButton button)
	{
		SwingUtil.removeButtonDecorations(button);
		button.setFont(FontManager.getRunescapeSmallFont());
		button.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		button.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		button.setFocusPainted(false);
		button.setBorder(BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR));
		button.setMargin(new Insets(2, 5, 2, 5));
		button.setOpaque(true);
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
	}

	private static final class TabSettings
	{
		boolean profitable;
		boolean descending = true;
		String volumePreset = "";
		String roiPreset = "";
		String profitPreset = "";
		String option = "";
		String sort = "";
		Map<String, String> minValues = new LinkedHashMap<>();
		Map<String, String> maxValues = new LinkedHashMap<>();
	}

	private static final class Preset
	{
		final String label;
		final String value;

		Preset(String label, String value)
		{
			this.label = label;
			this.value = value;
		}
	}

	private static final class RangeDefinition
	{
		final String key;
		final String label;

		RangeDefinition(String key, String label)
		{
			this.key = key;
			this.label = label;
		}
	}

	private static final class RangeInputs
	{
		final JTextField min;
		final JTextField max;

		RangeInputs(JTextField min, JTextField max)
		{
			this.min = min;
			this.max = max;
		}
	}

	private static final class SortChoice
	{
		final String label;
		final String value;

		SortChoice(String label, String value)
		{
			this.label = label;
			this.value = value;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private static final class OptionChoice
	{
		final String label;
		final String value;

		OptionChoice(String label, String value)
		{
			this.label = label;
			this.value = value;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private static final class ActiveChip
	{
		final String label;
		final Runnable remove;

		ActiveChip(String label, Runnable remove)
		{
			this.label = label;
			this.remove = remove;
		}
	}
}
