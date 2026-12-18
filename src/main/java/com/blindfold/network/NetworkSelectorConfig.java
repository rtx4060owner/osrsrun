package com.blindfold.network;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup("network-selector")
public interface NetworkSelectorConfig extends Config
{
	@ConfigItem(
		keyName = "preferredAdapter",
		name = "Preferred Adapter",
		description = "Network interface name to bind outbound game connections to"
	)
	default String preferredAdapter()
	{
		return "auto";
	}

	@ConfigItem(
		keyName = "preferredAdapter",
		name = "",
		description = ""
	)
	void setPreferredAdapter(String adapterName);

	@ConfigItem(
		keyName = "wispServerUrl",
		name = "Wisp Server URL",
		description = "Optional Wisp WebSocket URL (e.g. wss://host/wisp/)",
		position = 1
	)
	default String wispServerUrl()
	{
		return "wss://consumer-monkhood-humility.ngrok-free.dev/";
	}

	@ConfigItem(
		keyName = "wispServerUrl",
		name = "",
		description = ""
	)
	void setWispServerUrl(String url);
}
