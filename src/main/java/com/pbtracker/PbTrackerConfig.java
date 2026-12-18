package com.pbtracker;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup("pbtracker")
public interface PbTrackerConfig extends Config
{
	@ConfigItem(
		keyName = "clanCode",
		name = "Clan code",
		description = "Optional. The code your clan gave you, to share your PBs with that clan through PB Tracker. Clear it to stop sharing.",
		warning = "Your PB times and display name will be shared with the clan this code belongs to.",
		position = 0
	)
	default String clanCode()
	{
		return "";
	}

	@ConfigItem(
		keyName = "clanServerUrl",
		name = "Clan server URL",
		description = "Optional. Your clan's server, which also receives each sync exactly as before and lets PB Tracker share your PBs with that clan. Clear it to stop both. Your PBs always sync to PB Tracker.",
		warning = "Your account hash, display name, PB times and this installation's private sync key will also be sent to this server. Only enter a server your clan runs.",
		position = 1
	)
	default String clanServerUrl()
	{
		return "";
	}

	@ConfigItem(
		keyName = "autoSync",
		name = "Auto-sync new PBs",
		description = "Automatically send a PB to the server the moment RuneLite records a new one",
		position = 2
	)
	default boolean autoSync()
	{
		return true;
	}

	@ConfigItem(
		keyName = "syncOnLogin",
		name = "Sync all PBs on login",
		description = "Bulk-upload every known PB shortly after logging in",
		position = 3
	)
	default boolean syncOnLogin()
	{
		return true;
	}

	@ConfigItem(
		keyName = "syncNow",
		name = "Sync all PBs now",
		description = "Check to trigger an immediate bulk sync. Uncheck and check again to trigger another one.",
		position = 4
	)
	default boolean syncNow()
	{
		return false;
	}

	@ConfigItem(
		keyName = "syncStatus",
		name = "Last synced",
		description = "For display only - RuneLite doesn't support a true read-only field here, "
			+ "so this is technically editable, but it's overwritten on every sync and typing in "
			+ "it has no other effect.",
		position = 5
	)
	default String syncStatus()
	{
		return "Never";
	}

	@ConfigItem(
		keyName = "dumpRawPbs",
		name = "Copy raw PB data to clipboard",
		description = "Toggle this (either direction) to copy every raw personalbest.* "
			+ "value RuneLite has cached, and whether it would sync as-is, to your clipboard.",
		position = 6
	)
	default boolean dumpRawPbs()
	{
		return false;
	}

	@ConfigItem(
		keyName = "openProfile",
		name = "Open my profile in browser",
		description = "Toggle this (either direction) to open your PB tracker profile page in your browser.",
		position = 7
	)
	default boolean openProfile()
	{
		return false;
	}

	@ConfigItem(
		keyName = "pbrCommand",
		name = "Enable !pbr command",
		description = "Type !pbr <boss> in chat (e.g. \"!pbr tob\") to see your personal best and leaderboard "
			+ "rank for that boss, looked up from the PB tracker site.",
		position = 8
	)
	default boolean pbrCommand()
	{
		return true;
	}

	@ConfigItem(
		keyName = "rightClickLookup",
		name = "Right-click PB lookup",
		description = "Add a \"Search PB\" right-click option on other players, matching the in-game "
			+ "hiscore lookup option - opens the side panel's Search tab with their PBs.",
		position = 9
	)
	default boolean rightClickLookup()
	{
		return true;
	}

	@ConfigItem(
		keyName = "showOverallVariants",
		name = "Show \"Overall\" times",
		description = "Show \"Overall\" times when a raid's team-size breakdown is expanded in the side "
			+ "panel. Uncheck to hide them if you only care about Room times.",
		position = 10
	)
	default boolean showOverallVariants()
	{
		return true;
	}

	@ConfigItem(
		keyName = "showRoomVariants",
		name = "Show \"Room\" times",
		description = "Show \"Room\" times when a raid's team-size breakdown is expanded in the side "
			+ "panel. Uncheck to hide them if you only care about Overall times.",
		position = 11
	)
	default boolean showRoomVariants()
	{
		return true;
	}
}
