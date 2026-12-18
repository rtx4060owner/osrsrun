package com.blindfold.network;

import com.blindfold.network.LocalSocksProxy.AdapterInfo;
import com.google.inject.Provides;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;

@Slf4j
@PluginDescriptor(
	name = "Network Selector",
	description = "Choose which network adapter (Wi-Fi / Ethernet) to bind game connections to"
)
public class NetworkSelectorPlugin extends Plugin
{
	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private NetworkSelectorConfig config;

	private NavigationButton navButton;

	@Provides
	NetworkSelectorConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(NetworkSelectorConfig.class);
	}

	@Override
	protected void startUp()
	{
		LocalSocksProxy proxy = LocalSocksProxy.getInstance();
		if (proxy.getBindAddress() != null)
		{
			config.setPreferredAdapter(proxy.getBindAdapterName());
		}
		else
		{
			applySavedAdapter();
		}

		if (proxy.isWispConnected())
		{
			config.setWispServerUrl(proxy.getWispUrl());
		}

		NetworkSelectorPanel panel = new NetworkSelectorPanel(config);

		navButton = NavigationButton.builder()
			.tooltip("Network Selector")
			.icon(createIcon())
			.priority(10)
			.panel(panel)
			.build();

		clientToolbar.addNavigation(navButton);
	}

	@Override
	protected void shutDown()
	{
		if (navButton != null)
		{
			clientToolbar.removeNavigation(navButton);
			navButton = null;
		}
		LocalSocksProxy.getInstance().setBindAddress(null);
	}

	private void applySavedAdapter()
	{
		String preferred = config.preferredAdapter();
		for (AdapterInfo info : LocalSocksProxy.listAvailableAdapters())
		{
			if (info.getName().equals(preferred))
			{
				LocalSocksProxy.getInstance().setBindAddress(info.getAddress());
				return;
			}
		}
		LocalSocksProxy.getInstance().setBindAddress(null);
	}

	private static BufferedImage createIcon()
	{
		BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(new Color(0x4CAF50));
		g.fillOval(2, 2, 12, 12);
		g.setColor(Color.WHITE);
		g.drawOval(4, 2, 8, 12);
		g.drawLine(2, 8, 14, 8);
		g.dispose();
		return img;
	}
}
