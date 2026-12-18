package com.toofifty.easyblastfurnace.overlays;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.toofifty.easyblastfurnace.EasyBlastFurnaceConfig;
import com.toofifty.easyblastfurnace.EasyBlastFurnacePlugin;
import com.toofifty.easyblastfurnace.steps.BankItemStep;
import com.toofifty.easyblastfurnace.steps.ItemStep;
import com.toofifty.easyblastfurnace.steps.MethodStep;
import com.toofifty.easyblastfurnace.steps.ObjectStep;
import com.toofifty.easyblastfurnace.steps.TileStep;
import com.toofifty.easyblastfurnace.steps.WidgetStep;
import com.toofifty.easyblastfurnace.utils.MethodHandler;
import com.toofifty.easyblastfurnace.utils.ObjectManager;
import com.toofifty.easyblastfurnace.utils.Strings;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.Area;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.GameState;
import net.runelite.api.Perspective;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

@Singleton
public class HitboxOverlay extends Overlay
{
	private static final BasicStroke STROKE = new BasicStroke(2f);
	private static final Set<String> DRINK_ENERGY_TOOLTIPS = Set.of(
		Strings.DRINK_STAMINA_POTION,
		Strings.DRINK_EXTENDED_STAMINA_POTION,
		Strings.DRINK_SUPER_ENERGY_POTION,
		Strings.DRINK_ENERGY_POTION,
		Strings.DRINK_ENERGY_MIX,
		Strings.DRINK_SUPER_ENERGY_MIX,
		Strings.EAT_STRANGE_FRUIT
	);

	private final Client client;
	private final EasyBlastFurnaceConfig config;
	private final EasyBlastFurnacePlugin plugin;
	private final MethodHandler methodHandler;
	private final ObjectManager objectManager;

	@Inject
	public HitboxOverlay(
		Client client,
		EasyBlastFurnaceConfig config,
		EasyBlastFurnacePlugin plugin,
		MethodHandler methodHandler,
		ObjectManager objectManager
	)
	{
		this.client = client;
		this.config = config;
		this.plugin = plugin;
		this.methodHandler = methodHandler;
		this.objectManager = objectManager;

		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ALWAYS_ON_TOP);
		setPriority(PRIORITY_HIGHEST);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return null;
		}

		Widget bankItems = client.getWidget(InterfaceID.Bankmain.ITEMS);
		boolean bankOpen = bankItems != null && !bankItems.isHidden();
		Widget invWidget = bankOpen
			? client.getWidget(InterfaceID.Bankside.ITEMS)
			: client.getWidget(InterfaceID.Inventory.ITEMS);

		if (plugin.isBlackScreenEnabled())
		{
			drawFirstContainerItem(graphics, invWidget, Color.GREEN,
				ItemID.COAL_BAG, ItemID.COAL_BAG_DUMMY, ItemID.COAL_BAG_OPEN);
		}

		MethodStep[] steps = methodHandler.getSteps();
		if (steps == null)
		{
			return null;
		}

		if (methodHandler.isTargetClicked())
		{
			MethodStep predicted = methodHandler.getNextPredictedStep();
			if (predicted != null)
			{
				drawStep(graphics, predicted, Color.YELLOW, Color.YELLOW, bankOpen, bankItems, invWidget, false);
			}
		}

		for (MethodStep step : steps)
		{
			Color itemColor = isDrinkEnergyStep(step) ? Color.WHITE : config.itemOverlayColor();
			if (drawStep(graphics, step, itemColor, config.objectOverlayColor(), bankOpen, bankItems, invWidget, true))
			{
				return null;
			}
		}

		return null;
	}

	private boolean drawStep(
		Graphics2D graphics,
		MethodStep step,
		Color itemColor,
		Color objectColor,
		boolean bankOpen,
		Widget bankItems,
		Widget invWidget,
		boolean checkTakeBarWidget
	)
	{
		if (step instanceof BankItemStep && bankOpen)
		{
			for (int itemId : ((BankItemStep) step).getItemIds())
			{
				if (drawFirstContainerItem(graphics, bankItems, itemColor, itemId))
				{
					return true;
				}
			}
		}
		else if (step instanceof ItemStep)
		{
			for (int itemId : ((ItemStep) step).getItemIds())
			{
				if (drawFirstContainerItem(graphics, invWidget, itemColor, itemId))
				{
					return true;
				}
			}
		}
		else if (step instanceof WidgetStep)
		{
			Widget w = client.getWidget(((WidgetStep) step).getPackedWidgetId());
			if (w != null && !w.isHidden() && w.getBounds() != null)
			{
				drawHitbox(graphics, w.getBounds(), itemColor);
				return true;
			}
		}
		else if (step instanceof ObjectStep)
		{
			ObjectStep objectStep = (ObjectStep) step;
			if (checkTakeBarWidget && objectStep.getObjectId() == EasyBlastFurnacePlugin.BAR_DISPENSER)
			{
				Widget takeBarWidget = client.getWidget(InterfaceID.Skillmulti.A);
				if (takeBarWidget != null && !takeBarWidget.isHidden())
				{
					Rectangle bounds = takeBarWidget.getBounds();
					if (bounds != null && bounds.width > 0 && bounds.height > 0)
					{
						drawHitbox(graphics, bounds, itemColor);
						return true;
					}
				}
			}

			GameObject obj = objectManager.get(objectStep.getObjectId());
			Shape shape = obj != null ? obj.getClickbox() : null;
			if (shape != null)
			{
				Shape drawShape = subtractUiBounds(shape, bankOpen);
				if (drawShape != null)
				{
					drawHitbox(graphics, drawShape, objectColor);
					return true;
				}
			}
		}
		else if (step instanceof TileStep)
		{
			LocalPoint lp = LocalPoint.fromWorld(client.getTopLevelWorldView(), ((TileStep) step).getWorldPoint());
			if (lp != null)
			{
				Polygon poly = Perspective.getCanvasTilePoly(client, lp);
				if (poly != null)
				{
					Shape drawShape = subtractUiBounds(poly, bankOpen);
					if (drawShape != null)
					{
						drawHitbox(graphics, drawShape, objectColor);
						return true;
					}
				}
			}
		}

		return false;
	}

	private static boolean isDrinkEnergyStep(MethodStep step)
	{
		String tooltip = step.getTooltip();
		return tooltip != null && DRINK_ENERGY_TOOLTIPS.contains(tooltip);
	}

	private Shape subtractUiBounds(Shape shape, boolean bankOpen)
	{
		Area area = new Area(shape);
		if (bankOpen)
		{
			subtractWidgetBounds(area, InterfaceID.Bankmain.UNIVERSE);
			subtractWidgetBounds(area, InterfaceID.Bankmain.FRAME);
			subtractWidgetBounds(area, InterfaceID.Bankside.ITEMS);
		}
		else
		{
			subtractWidgetBounds(area, InterfaceID.Inventory.ITEMS);
			subtractWidgetBounds(area, InterfaceID.ToplevelOsrsStretch.SIDE_CONTAINER);
			subtractWidgetBounds(area, InterfaceID.ToplevelPreEoc.SIDE_CONTAINER);
		}
		return area.isEmpty() ? null : area;
	}

	private void subtractWidgetBounds(Area area, int widgetId)
	{
		Widget w = client.getWidget(widgetId);
		if (w != null && !w.isHidden())
		{
			Rectangle bounds = w.getBounds();
			if (bounds != null && bounds.width > 0 && bounds.height > 0)
			{
				area.subtract(new Area(bounds));
			}
		}
	}

	private boolean drawFirstContainerItem(Graphics2D graphics, Widget container, Color color, int... itemIds)
	{
		if (container == null || container.isHidden())
		{
			return false;
		}
		Widget[] children = container.getDynamicChildren();
		if (children == null)
		{
			return false;
		}
		for (int itemId : itemIds)
		{
			for (Widget item : children)
			{
				if (item != null && !item.isHidden() && item.getItemId() == itemId)
				{
					Rectangle bounds = item.getBounds();
					if (bounds != null && bounds.width > 0 && bounds.height > 0)
					{
						drawHitbox(graphics, bounds, color);
						return true;
					}
				}
			}
		}
		return false;
	}

	private static void drawHitbox(Graphics2D graphics, Shape shape, Color color)
	{
		Color fill = new Color(color.getRed(), color.getGreen(), color.getBlue(), 50);
		graphics.setColor(fill);
		graphics.fill(shape);
		graphics.setColor(color);
		graphics.setStroke(STROKE);
		graphics.draw(shape);
	}
}
