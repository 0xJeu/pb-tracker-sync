package com.pbtracker;

import com.google.gson.Gson;
import java.lang.reflect.Field;
import net.runelite.client.events.ConfigChanged;
import org.junit.Test;
import static org.junit.Assert.*;

public class TfaScopeCaptureTest
{
	@Test public void endpointChangeRearmsCaptureForTheNewScope() throws Exception
	{
		PbTrackerPlugin plugin = new PbTrackerPlugin();
		set(plugin, "accountHash", "disposable-account");
		set(plugin, "checklistScopeActive", "disposable-account|old-server|normal");
		set(plugin, "syncClient", new SyncClient(null, new Gson(), new PbTrackerConfig()
		{
			@Override public String apiBaseUrl() { return "http://127.0.0.1:12345"; }
		}));
		ConfigChanged event = new ConfigChanged();
		event.setGroup("pbtracker");
		event.setKey("apiBaseUrl");
		plugin.onConfigChanged(event);
		assertEquals(Boolean.TRUE, get(plugin, "tfaCaptureInvalidated"));
		assertNotEquals("disposable-account|old-server|normal", get(plugin, "checklistScopeActive"));
	}

	private static void set(Object object, String name, Object value) throws Exception
	{
		Field field = object.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.set(object, value);
	}

	private static Object get(Object object, String name) throws Exception
	{
		Field field = object.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field.get(object);
	}
}
