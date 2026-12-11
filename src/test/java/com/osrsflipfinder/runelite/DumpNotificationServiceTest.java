package com.osrsflipfinder.runelite;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DumpNotificationServiceTest
{
	@Test
	public void includesRecentTenPercentDumpsAtMinimumConfidence()
	{
		long nowMs = 1_800_000_000_000L;
		FlipSuggestionsClient.FlipSuggestion item = suggestion(
			"dump", -10.0, 70.0, nowMs - DumpNotificationService.RECENT_WINDOW_MS);

		assertTrue(DumpNotificationService.isRecentHighConfidenceDump(item, nowMs));
	}

	@Test
	public void rejectsWeakStaleOrNonDumpSignals()
	{
		long nowMs = 1_800_000_000_000L;
		assertFalse(DumpNotificationService.isRecentHighConfidenceDump(
			suggestion("dump", -9.99, 90.0, nowMs), nowMs));
		assertFalse(DumpNotificationService.isRecentHighConfidenceDump(
			suggestion("dump", -20.0, 69.99, nowMs), nowMs));
		assertFalse(DumpNotificationService.isRecentHighConfidenceDump(
			suggestion("dump", -20.0, 90.0, nowMs - DumpNotificationService.RECENT_WINDOW_MS - 1), nowMs));
		assertFalse(DumpNotificationService.isRecentHighConfidenceDump(
			suggestion("pump", -20.0, 90.0, nowMs), nowMs));
		assertFalse(DumpNotificationService.isRecentHighConfidenceDump(
			suggestion("dump", Double.NaN, 90.0, nowMs), nowMs));
	}

	@Test
	public void acceptsUnixSecondTradeTimestamps()
	{
		long nowMs = 1_800_000_000_000L;
		FlipSuggestionsClient.FlipSuggestion item = suggestion(
			"dump", -15.0, 80.0, (nowMs - 30_000L) / 1000L);

		assertTrue(DumpNotificationService.isRecentHighConfidenceDump(item, nowMs));
	}

	private static FlipSuggestionsClient.FlipSuggestion suggestion(
		String signal,
		double change,
		double confidence,
		long lastTrade
	)
	{
		FlipSuggestionsClient.FlipSuggestion item = new FlipSuggestionsClient.FlipSuggestion();
		item.id = "4151";
		item.name = "Abyssal whip";
		item.signal = signal;
		item.priceChangePercent = change;
		item.confidence = confidence;
		item.lastTrade = lastTrade;
		return item;
	}
}
