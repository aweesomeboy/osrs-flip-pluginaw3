package com.osrsflipfinder.runelite;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class FlipSuggestionsPanelTest
{
	@Test
	public void parsesCashStackSuffixesAndRejectsValuesOutsideApiRange()
	{
		assertEquals(Long.valueOf(5_000_000L), FlipSuggestionsPanel.parseCash("5m"));
		assertEquals(Long.valueOf(500_000L), FlipSuggestionsPanel.parseCash("500k"));
		assertEquals(Long.valueOf(1_200_000_000L), FlipSuggestionsPanel.parseCash("1.2b"));
		assertEquals(Long.valueOf(12_500L), FlipSuggestionsPanel.parseCash("12.5k"));
		assertEquals(Long.valueOf(0L), FlipSuggestionsPanel.parseCash(""));
		assertNull(FlipSuggestionsPanel.parseCash("-1m"));
		assertNull(FlipSuggestionsPanel.parseCash("2.2b"));
		assertNull(FlipSuggestionsPanel.parseCash("five million"));
	}

	@Test
	public void limitsSuggestionRefreshesToOncePerMinute()
	{
		assertEquals(400, FlipSuggestionsPanel.nextFetchDelay(400, 0, 30_000));
		assertEquals(41_000, FlipSuggestionsPanel.nextFetchDelay(400, 10_000, 29_000));
		assertEquals(400, FlipSuggestionsPanel.nextFetchDelay(400, 10_000, 70_000));
	}
}
