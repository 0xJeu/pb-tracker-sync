package com.pbtracker;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import net.runelite.api.ChatMessageType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.eventbus.EventBus;
import org.junit.Test;

import static org.junit.Assert.*;

public class ClanSettingsTest
{
	private static final String URL = "https://bot.claneurope.cc/api/webhook/pb";
	private static final String NOTICE = "[PB Tracker] PB Tracker Sync now always syncs to PB Tracker, including the names and times of every personal best RuneLite records.";

	static class Store implements PersistedFingerprintStore.ConfigStore
	{
		final Map<String, String> values = new HashMap<>();
		public String get(String key) { return values.get(key); }
		public void set(String key, String value) { values.put(key, value); }
		public void unset(String key) { values.remove(key); }
	}

	@Test
	public void chatNoticeUsesRuneLiteColors()
	{
		String expected = "<colHIGHLIGHT>[PB Tracker]<colNORMAL> Ready";
		QueuedMessage notice = PbTrackerPlugin.chatNotice("[PB Tracker] Ready");
		assertEquals(ChatMessageType.GAMEMESSAGE, notice.getType());
		assertEquals(expected, notice.getRuneLiteFormattedMessage());
		assertEquals(expected, PbTrackerPlugin.chatNotice("Ready").getRuneLiteFormattedMessage());
	}

	private static class ChatQueue
	{
		final ClientThread thread = new ClientThread()
		{
			@Override
			public void invokeLater(Runnable task)
			{
				task.run();
			}
		};

		final ChatMessageManager manager;
		final Queue<?> messages;

		ChatQueue() throws Exception
		{
			// RuneLite exposes neither the manager constructor nor its pending messages.
			Constructor<?> constructor = ChatMessageManager.class.getDeclaredConstructors()[0];
			constructor.setAccessible(true);
			manager = (ChatMessageManager) constructor.newInstance(null, null, thread, new EventBus());
			Field pending = ChatMessageManager.class.getDeclaredField("queuedMessages");
			pending.setAccessible(true);
			messages = (Queue<?>) pending.get(manager);
		}

		void assertOnly(String text)
		{
			assertEquals(1, messages.size());
			QueuedMessage message = (QueuedMessage) messages.remove();
			assertEquals(PbTrackerPlugin.chatNotice(text).getRuneLiteFormattedMessage(),
				message.getRuneLiteFormattedMessage());
		}
	}

	@Test
	public void loginQueuesUpdateNoticeOnlyOnce() throws Exception
	{
		Store settings = new Store();
		ChatQueue chat = new ChatQueue();
		PbTrackerPlugin.queueUpdateNotice(settings, chat.thread, chat.manager);
		chat.assertOnly(NOTICE);
		PbTrackerPlugin.queueUpdateNotice(settings, chat.thread, chat.manager);
		assertTrue(chat.messages.isEmpty());
	}

	@Test
	public void timingReminderQueuesOnceWhenDisabled() throws Exception
	{
		ChatQueue chat = new ChatQueue();
		PreciseTimingReminder reminder = new PreciseTimingReminder();
		PbTrackerPlugin.queueTimingReminder(reminder, "player", true, chat.manager);
		assertTrue(chat.messages.isEmpty());
		PbTrackerPlugin.queueTimingReminder(reminder, "player", false, chat.manager);
		chat.assertOnly(PreciseTimingReminder.CHAT);
		PbTrackerPlugin.queueTimingReminder(reminder, "player", false, chat.manager);
		assertTrue(chat.messages.isEmpty());
	}

	@Test
	public void checklistFeedbackQueuesOnlyForCurrentScope() throws Exception
	{
		ChatQueue chat = new ChatQueue();
		PbTrackerPlugin.queueChecklistFeedback("player", "other", "Confirmed", chat.manager);
		assertTrue(chat.messages.isEmpty());
		PbTrackerPlugin.queueChecklistFeedback("player", "player", "Confirmed", chat.manager);
		chat.assertOnly("Confirmed");
	}

	@Test
	public void validation()
	{
		assertEquals(URL, SyncClient.normalizeClanServerUrl(" " + URL + "/ "));
		for (String local : new String[]{"http://localhost:3000", "http://127.0.0.1:3000"})
		{
			assertEquals(local, SyncClient.normalizeClanServerUrl(local));
		}
		for (String invalid : new String[]{"http://example.com", SyncClient.DEFAULT_API_BASE_URL,
			"HTTPS://OSRS-PB-TRACKER-BACKEND.VERCEL.APP/", SyncClient.DEFAULT_API_BASE_URL + "./path",
			URL + "?x", URL + "#x", "https://user:pass@example.com", " ", "not a url"})
		{
			assertNull(invalid, SyncClient.normalizeClanServerUrl(invalid));
		}
		String old = System.setProperty("pbtracker.apiBaseUrl", "http://127.0.0.1:5678");
		try
		{
			assertNotNull(SyncClient.normalizeClanServerUrl("http://127.0.0.1:1234/api/webhook/pb"));
		}
		finally
		{
			if (old == null) System.clearProperty("pbtracker.apiBaseUrl");
			else System.setProperty("pbtracker.apiBaseUrl", old);
		}
	}

	@Test
	public void migrationAndNoticeRunOnce()
	{
		assertEquals(URL, PbTrackerPlugin.migratedClanServerUrl(URL + "/", ""));
		Store store = new Store();
		store.set("apiBaseUrl", URL);
		PbTrackerPlugin.migrateLegacyApiBaseUrl(store);
		Map<String, String> expected = Map.of("clanServerUrl", URL, "clanUrlMigrated", "true");
		assertEquals(expected, store.values);
		PbTrackerPlugin.migrateLegacyApiBaseUrl(store);
		assertEquals(expected, store.values);
		assertEquals(NOTICE + " Your previous server (bot.claneurope.cc) is now your Clan server URL and still receives your syncs. Clear it in the plugin settings to stop.",
			PbTrackerPlugin.takeUpdateNotice(store));
		assertEquals(Map.of("clanServerUrl", URL, "updateNoticeShown", "true"), store.values);
		assertNull(PbTrackerPlugin.takeUpdateNotice(store));
	}

	@Test
	public void noMigration()
	{
		for (String old : new String[]{null, " ", SyncClient.DEFAULT_API_BASE_URL, "http://example.com", URL})
		{
			Store store = new Store();
			if (URL.equals(old)) store.set("clanServerUrl", "https://existing.example");
			Map<String, String> expected = Map.copyOf(store.values);
			if (old != null) store.set("apiBaseUrl", old);
			assertNull(PbTrackerPlugin.migratedClanServerUrl(old, store.get("clanServerUrl")));
			PbTrackerPlugin.migrateLegacyApiBaseUrl(store);
			assertEquals(expected, store.values);
			assertEquals(NOTICE, PbTrackerPlugin.takeUpdateNotice(store));
			assertNull(PbTrackerPlugin.takeUpdateNotice(store));
		}
	}

	@Test
	public void choiceAndDestination()
	{
		SyncClient.ClanChoice code = SyncClient.clanChoice(" k7qm-2xra ", URL);
		assertEquals("k7qm-2xra", code.clanCode);
		assertNull(code.legacyClanUrl);
		SyncClient.ClanChoice legacy = SyncClient.clanChoice(" ", URL + "/");
		assertNull(legacy.clanCode);
		assertEquals(URL, legacy.legacyClanUrl);
		SyncClient.ClanChoice clear = SyncClient.clanChoice("", "invalid");
		assertEquals("", clear.clanCode);
		assertNull(clear.legacyClanUrl);
		String digest = SyncFingerprint.compute("a", "b", Map.of(), code.destination("ours"));
		assertEquals(digest, SyncFingerprint.compute("a", "b", Map.of(), code.destination("ours")));
		for (String other : new String[]{code.destination("other"), legacy.destination("ours"),
			SyncClient.clanChoice("other", URL).destination("ours"),
			SyncClient.clanChoice(code.clanCode, "").destination("ours")})
		{
			assertNotEquals(digest, SyncFingerprint.compute("a", "b", Map.of(), other));
		}
	}

	@Test
	public void rawKeysAreOnlyFilteredForFiniteValuesAndSize()
	{
		assertNull(PbTrackerPlugin.rawPbsForSync(Map.of()));
		assertEquals(Map.of("chambers of xeric 2 players", 2d, "tztok-jad", 1d),
			PbTrackerPlugin.rawPbsForSync(Map.of("chambers of xeric 2 players", 2d, "tztok-jad", 1d,
				"x", Double.NaN, "y", Double.POSITIVE_INFINITY, "z", Double.NEGATIVE_INFINITY)));
		Map<String, Double> input = new HashMap<>();
		for (int i = 1500; i >= 1000; i--) input.put("boss" + i, (double) i);
		Map<String, Double> capped = PbTrackerPlugin.rawPbsForSync(input);
		input.remove("boss1500");
		assertEquals(input, capped);
	}
}
