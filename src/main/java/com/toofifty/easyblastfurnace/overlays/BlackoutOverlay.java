package com.toofifty.easyblastfurnace.overlays;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.toofifty.easyblastfurnace.EasyBlastFurnaceConfig;
import com.toofifty.easyblastfurnace.EasyBlastFurnacePlugin;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import net.runelite.api.Client;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

@Singleton
public class BlackoutOverlay extends Overlay
{
	private final Client client;
	private final EasyBlastFurnaceConfig config;
	private final EasyBlastFurnacePlugin plugin;

	@Inject
	public BlackoutOverlay(Client client, EasyBlastFurnaceConfig config, EasyBlastFurnacePlugin plugin)
	{
		this.client = client;
		this.config = config;
		this.plugin = plugin;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ALWAYS_ON_TOP);
		setPriority(PRIORITY_LOW);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!plugin.isBlackScreenEnabled())
		{
			return null;
		}
		int opacity = Math.max(0, Math.min(100, config.blackOpacity()));
		if (opacity == 0)
		{
			return null;
		}
		int alpha = (int) Math.round(opacity * 2.55);
		graphics.setColor(new Color(0, 0, 0, alpha));
		graphics.fillRect(0, 0, client.getCanvasWidth(), client.getCanvasHeight());
		return null;
	}
}
