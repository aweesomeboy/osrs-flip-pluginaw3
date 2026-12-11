package com.osrsflipfinder.runelite;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.Notifier;
import okhttp3.Call;

/** Polls GP Pilot Market Flux for recent, high-confidence dump signals. */
@Slf4j
@Singleton
class DumpNotificationService
{
	static final double MIN_DROP_PERCENT = 10.0;
	static final double MIN_CONFIDENCE = 70.0;
	static final long RECENT_WINDOW_MS = TimeUnit.MINUTES.toMillis(5);
	private static final long POLL_INTERVAL_SECONDS = 60L;
	private static final int MAX_TRACKED_ITEMS = 256;

	private final FlipSuggestionsClient client;
	private final FlipFinderConfig config;
	private final ScheduledExecutorService executorService;
	private final Notifier notifier;
	private final AtomicBoolean requestInProgress = new AtomicBoolean();
	private final Map<String, Long> lastNotifiedAt = new LinkedHashMap<>();

	private volatile boolean started;
	private ScheduledFuture<?> pollTask;
	private volatile Call activeCall;

	@Inject
	DumpNotificationService(
		FlipSuggestionsClient client,
		FlipFinderConfig config,
		ScheduledExecutorService executorService,
		Notifier notifier
	)
	{
		this.client = client;
		this.config = config;
		this.executorService = executorService;
		this.notifier = notifier;
	}

	synchronized void start()
	{
		started = true;
		updateSchedule();
	}

	synchronized void shutdown()
	{
		started = false;
		cancelPolling();
		Call call = activeCall;
		if (call != null)
		{
			call.cancel();
		}
	}

	synchronized void updateSchedule()
	{
		if (!started)
		{
			return;
		}
		if (config.enableDumpNotifications())
		{
			if (pollTask == null || pollTask.isCancelled() || pollTask.isDone())
			{
				pollTask = executorService.scheduleWithFixedDelay(
					this::poll, 0, POLL_INTERVAL_SECONDS, TimeUnit.SECONDS);
			}
			return;
		}

		cancelPolling();
		Call call = activeCall;
		if (call != null)
		{
			call.cancel();
		}
	}

	static boolean isRecentHighConfidenceDump(
		FlipSuggestionsClient.FlipSuggestion item,
		long referenceTimeMs
	)
	{
		if (item == null || item.signal == null || !"dump".equalsIgnoreCase(item.signal)
			|| item.priceChangePercent == null || item.priceChangePercent > -MIN_DROP_PERCENT
			|| item.confidence == null || item.confidence < MIN_CONFIDENCE || item.lastTrade == null)
		{
			return false;
		}
		if (!Double.isFinite(item.priceChangePercent) || !Double.isFinite(item.confidence)
			|| item.name == null || item.name.trim().isEmpty())
		{
			return false;
		}

		long tradeTimeMs = timestampToMillis(item.lastTrade);
		long ageMs = referenceTimeMs - tradeTimeMs;
		return ageMs >= 0 && ageMs <= RECENT_WINDOW_MS;
	}

	private void poll()
	{
		if (!started || !config.enableDumpNotifications() || !requestInProgress.compareAndSet(false, true))
		{
			return;
		}

		Map<String, String> parameters = new HashMap<>();
		parameters.put("radar", "dump");
		parameters.put("minConfidence", String.valueOf((int) MIN_CONFIDENCE));
		parameters.put("sort", "fluxChange");
		parameters.put("direction", "asc");
		parameters.put("limit", "100");
		try
		{
			activeCall = client.fetch(FlipSuggestionsClient.Tab.FLUX, parameters,
				new FlipSuggestionsClient.Callback()
				{
					@Override
					public void onSuccess(FlipSuggestionsClient.FlipSuggestionsResponse response)
					{
						try
						{
							processResponse(response);
						}
						finally
						{
							activeCall = null;
							requestInProgress.set(false);
						}
					}

					@Override
					public void onFailure(java.io.IOException exception, int statusCode)
					{
						log.debug("Could not check recent Market Flux dumps (HTTP {})", statusCode, exception);
						activeCall = null;
						requestInProgress.set(false);
					}
				});
		}
		catch (RuntimeException exception)
		{
			log.debug("Could not create Market Flux dump notification request", exception);
			activeCall = null;
			requestInProgress.set(false);
		}
	}

	private void processResponse(FlipSuggestionsClient.FlipSuggestionsResponse response)
	{
		if (!started || !config.enableDumpNotifications())
		{
			return;
		}

		long referenceTimeMs = parseReferenceTime(response.priceUpdatedAt);
		long observedAtMs = System.currentTimeMillis();
		for (FlipSuggestionsClient.FlipSuggestion item : response.items)
		{
			if (isRecentHighConfidenceDump(item, referenceTimeMs) && shouldNotify(item.id, observedAtMs))
			{
				notifier.notify(String.format(
					Locale.US,
					"High-confidence dump: %s down %.1f%% in the last 5 min (confidence %.0f).",
					item.name,
					Math.abs(item.priceChangePercent),
					item.confidence
				));
			}
		}
	}

	private synchronized boolean shouldNotify(String itemId, long nowMs)
	{
		if (itemId == null || itemId.isEmpty())
		{
			return false;
		}
		Long lastTime = lastNotifiedAt.get(itemId);
		if (lastTime != null && nowMs - lastTime < RECENT_WINDOW_MS)
		{
			return false;
		}

		lastNotifiedAt.put(itemId, nowMs);
		while (lastNotifiedAt.size() > MAX_TRACKED_ITEMS)
		{
			lastNotifiedAt.remove(lastNotifiedAt.keySet().iterator().next());
		}
		return true;
	}

	private long parseReferenceTime(String priceUpdatedAt)
	{
		if (priceUpdatedAt != null)
		{
			try
			{
				return Instant.parse(priceUpdatedAt).toEpochMilli();
			}
			catch (DateTimeParseException exception)
			{
				log.debug("Market Flux response has an invalid update timestamp: {}", priceUpdatedAt);
			}
		}
		return System.currentTimeMillis();
	}

	private static long timestampToMillis(long timestamp)
	{
		return timestamp < 1_000_000_000_000L ? TimeUnit.SECONDS.toMillis(timestamp) : timestamp;
	}

	private void cancelPolling()
	{
		if (pollTask != null)
		{
			pollTask.cancel(false);
			pollTask = null;
		}
	}
}
