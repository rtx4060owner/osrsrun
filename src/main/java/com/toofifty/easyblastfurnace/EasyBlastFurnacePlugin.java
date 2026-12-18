package com.toofifty.easyblastfurnace;

import com.google.inject.Inject;
import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.toofifty.easyblastfurnace.overlays.*;
import com.toofifty.easyblastfurnace.state.BlastFurnaceState;
import com.toofifty.easyblastfurnace.utils.MethodHandler;
import com.toofifty.easyblastfurnace.utils.ObjectManager;
import com.toofifty.easyblastfurnace.utils.SessionStatistics;
import com.toofifty.easyblastfurnace.utils.Strings;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.GameState;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.*;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.OverlayMenuClicked;
import net.runelite.client.input.KeyManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import net.runelite.client.util.HotkeyListener;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Singleton
@PluginDescriptor(
    name = "Easy Blast Furnace",
    description = "Helps you train at the blast furnace more efficiently"
)
public class EasyBlastFurnacePlugin extends Plugin
{
	public static final int CONVEYOR_BELT = ObjectID.BLAST_FURNACE_CONVEYER_BELT_CLICKABLE;
	public static final int BAR_DISPENSER = ObjectID.BLAST_FURNACE_DISPENSER;
	public static final int BANK_CHEST = ObjectID.BLAST_BANK_CHEST;


    public static final WorldPoint PICKUP_POSITION = new WorldPoint(1940, 4962, 0);

    private static final Pattern COAL_FULL_MESSAGE = Pattern.compile(Strings.COAL_FULL);
    private static final Pattern COAL_EMPTY_MESSAGE = Pattern.compile(Strings.COAL_EMPTY);

    @Inject
    private Client client;

    @Inject
    private ClientThread clientThread;

    @Inject
    private OverlayManager overlayManager;

    @Inject
    private TooltipManager tooltipManager;

    @Inject
    private KeyManager keyManager;

    @Inject
    private BlackoutOverlay blackoutOverlay;

    @Inject
    private HitboxOverlay hitboxOverlay;

    private final Set<Widget> hiddenTextWidgets = new HashSet<>();

    @Inject
    private EasyBlastFurnaceConfig config;

    @Inject
    private BlastFurnaceState state;

    @Inject
    private ObjectManager objectManager;

    @Inject
    private InstructionOverlay instructionOverlay;

    @Inject
    private StatisticsOverlay statisticsOverlay;

    @Inject
    private ItemStepOverlay itemStepOverlay;

    @Inject
    private BankItemStepOverlay bankItemStepOverlay;

    @Inject
    private WidgetStepOverlay widgetStepOverlay;

    @Inject
    private ObjectStepOverlay objectStepOverlay;

    @Inject
    private TileStepOverlay tileStepOverlay;

    @Inject
    private CoalBagOverlay coalBagOverlay;

    @Getter
    @Inject
    private MethodHandler methodHandler;

    @Inject
    private SessionStatistics statistics;

    @Getter
    private boolean isEnabled = false;

    @Getter
    private boolean blackScreenEnabled = true;

    private final HotkeyListener blackScreenHotkeyListener = new HotkeyListener(() -> config.blackScreenHotkey())
    {
        @Override
        public void hotkeyPressed()
        {
            blackScreenEnabled = !blackScreenEnabled;
            if (!blackScreenEnabled)
            {
                clientThread.invokeLater(EasyBlastFurnacePlugin.this::restoreHiddenTextWidgets);
            }
        }
    };

    @Getter
    private int lastCheckTick = 0;
    private int oreOntoConveyorCount = 0;
	private boolean cachePotions = true;
	private Set<Integer> potionStoreVars;

    @Override
    public void startUp()
    {
        blackScreenEnabled = true;
        keyManager.registerKeyListener(blackScreenHotkeyListener);
        overlayManager.add(blackoutOverlay);
        overlayManager.add(hitboxOverlay);
        clientThread.invokeLater(this::scanExistingObjects);
    }

    private void scanExistingObjects()
    {
        if (client.getGameState() != GameState.LOGGED_IN)
        {
            return;
        }
        WorldView wv = client.getTopLevelWorldView();
        Scene scene = wv != null ? wv.getScene() : null;
        if (scene == null)
        {
            return;
        }
        Tile[][][] tiles = scene.getTiles();
        if (tiles == null)
        {
            return;
        }
        int plane = wv.getPlane();
        if (plane < 0 || plane >= tiles.length)
        {
            return;
        }
        for (Tile[] row : tiles[plane])
        {
            if (row == null) continue;
            for (Tile tile : row)
            {
                if (tile == null) continue;
                for (GameObject obj : tile.getGameObjects())
                {
                    if (obj == null) continue;
                    int id = obj.getId();
                    if (id == BANK_CHEST)
                    {
                        objectManager.add(obj);
                    }
                    else if (id == CONVEYOR_BELT || id == BAR_DISPENSER)
                    {
                        objectManager.add(obj);
                        isEnabled = true;
                    }
                }
            }
        }
        if (isEnabled)
        {
            methodHandler.setMethodFromInventory();
            state.update();
            methodHandler.next();
        }
    }

    @Override
    public void shutDown()
    {
        isEnabled = false;
        statistics.clear();
        methodHandler.clear();

        keyManager.unregisterKeyListener(blackScreenHotkeyListener);
        overlayManager.remove(blackoutOverlay);
        overlayManager.remove(hitboxOverlay);
        clientThread.invokeLater(this::restoreHiddenTextWidgets);
    }

    @Subscribe
    public void onOverheadTextChanged(OverheadTextChanged event)
    {
        if (!blackScreenEnabled)
        {
            return;
        }
        if (event.getActor() != null)
        {
            event.getActor().setOverheadText(null);
        }
    }

    @Subscribe
    public void onBeforeRender(BeforeRender event)
    {
        if (!blackScreenEnabled)
        {
            return;
        }
        tooltipManager.clear();

        Widget[] roots = client.getWidgetRoots();
        if (roots != null)
        {
            for (Widget root : roots)
            {
                hideTextInTree(root);
            }
        }

        int[] mouseoverIds = {
            InterfaceID.ToplevelOsrsStretch.MOUSEOVER,
            InterfaceID.ToplevelPreEoc.MOUSEOVER,
            InterfaceID.Toplevel.MOUSEOVER
        };
        for (int id : mouseoverIds)
        {
            Widget w = client.getWidget(id);
            if (w != null && !w.isSelfHidden())
            {
                w.setHidden(true);
                hiddenTextWidgets.add(w);
            }
        }
    }

    private void hideTextInTree(Widget widget)
    {
        if (widget == null)
        {
            return;
        }
        int type = widget.getType();
        if ((type == WidgetType.TEXT || type == WidgetType.IF1_TOOLTIP) && !widget.isSelfHidden())
        {
            widget.setHidden(true);
            hiddenTextWidgets.add(widget);
        }
        hideTextInArray(widget.getStaticChildren());
        hideTextInArray(widget.getDynamicChildren());
        hideTextInArray(widget.getNestedChildren());
    }

    private void hideTextInArray(Widget[] children)
    {
        if (children == null)
        {
            return;
        }
        for (Widget child : children)
        {
            hideTextInTree(child);
        }
    }

    private void restoreHiddenTextWidgets()
    {
        if (hiddenTextWidgets.isEmpty())
        {
            return;
        }
        for (Widget widget : hiddenTextWidgets)
        {
            widget.setHidden(false);
        }
        hiddenTextWidgets.clear();
    }

    @Subscribe
    public void onGameObjectSpawned(GameObjectSpawned event)
    {
        GameObject gameObject = event.getGameObject();

        switch (gameObject.getId()) {
            case BANK_CHEST:
                objectManager.add(gameObject);
                break;
            case CONVEYOR_BELT:
            case BAR_DISPENSER:
                objectManager.add(gameObject);
                if (!isEnabled)
                {
                    isEnabled = true;
                    methodHandler.setMethodFromInventory();
                    state.update();
                    methodHandler.next();
                }
                break;
        }
    }

    @Subscribe
    public void onGameObjectDespawned(GameObjectDespawned event)
    {
        GameObject gameObject = event.getGameObject();

        switch (gameObject.getId()) {
            case CONVEYOR_BELT:
            case BAR_DISPENSER:
                if (config.clearMethodOnExit()) methodHandler.clear();
                if (config.clearStatisticsOnExit()) statistics.clear();
                isEnabled = false;
        }
    }

    @Subscribe
    public void onGameStateChanged(GameStateChanged event)
    {
        if (event.getGameState() != GameState.LOGGED_IN) {
            if (config.clearMethodOnLogout()) methodHandler.clear();
            if (config.clearStatisticsOnLogout()) statistics.clear();
            isEnabled = false;
        }
    }

    @Subscribe
    public void onItemContainerChanged(ItemContainerChanged event)
    {
        if (!isEnabled) return;

        if (event.getContainerId() == InventoryID.INV) {
            methodHandler.setMethodFromInventory();
            state.update();
        }

        // handle any inventory or bank changes
        methodHandler.next();
    }

    @Subscribe
    public void onVarbitChanged(VarbitChanged varbitChanged)
    {
        if (!isEnabled) return;

		if (potionStoreVars != null && potionStoreVars.contains(varbitChanged.getVarpId()))
		{
			cachePotions = true;
		}

        statistics.onFurnaceUpdate();
        state.update();

        // handle furnace ore/bar quantity changes
        methodHandler.next();
    }

    @Subscribe
    public void onConfigChanged(ConfigChanged event) {
        if (Objects.equals(event.getGroup(), "easy-blastfurnace") && Objects.equals(event.getKey(), "potionMode")) {
            clientThread.invokeLater(() -> methodHandler.next());
        }
    }

    @Subscribe
    public void onChatMessage(ChatMessage event)
    {
        if (!isEnabled) return;
        if (event.getType() != ChatMessageType.GAMEMESSAGE && event.getType() != ChatMessageType.SPAM) return;

        String message = event.getMessage();
        int maxConveyorCount = state.getCoalBag().getMaxCoal() == 27 ? 2 : 3;
        Matcher emptyMatcher = COAL_EMPTY_MESSAGE.matcher(message);
        Matcher filledMatcher = COAL_FULL_MESSAGE.matcher(message);

        if (emptyMatcher.matches()) {
            state.getCoalBag().empty();
        }

        if (filledMatcher.matches()) {
            int addedCoal = Integer.parseInt(filledMatcher.group(1));
            state.getCoalBag().setCoal(state.getCoalBag().getCoal() + addedCoal);
        }

        if (message.equals("All your ore goes onto the conveyor belt.")) {
            if (state.getInventory().has(ItemID.COAL)) {
                oreOntoConveyorCount++;
            } else {
                oreOntoConveyorCount = 1;
            }
        }

        // After emptying coal bag onto conveyor, ensure coal amount is 0.
        if (maxConveyorCount == oreOntoConveyorCount) {
            oreOntoConveyorCount = 0;
            if (state.getCoalBag().getCoal() > 1) state.getCoalBag().setCoal(0);
        }

        // handle coal bag changes
        methodHandler.next();
    }

    @Subscribe
    public void onMenuOptionClicked(MenuOptionClicked event)
    {
        if (!isEnabled) return;

        methodHandler.onTargetMenuClicked(event);

        if (event.getMenuOption().equals(Strings.DRINK)) statistics.drinkStamina();

        // Because menu option events can happen multiple times per tick, this is needed to prevent duplicate coal bag empty events.
        final int currentTick = client.getTickCount();
        if (lastCheckTick == currentTick)
        {
            return;
        }
        lastCheckTick = currentTick;

        if (event.getMenuOption().equals(Strings.EMPTY)) state.getCoalBag().empty();

        // handle coal bag changes
        methodHandler.next();
    }

    @Subscribe
    public void onOverlayMenuClicked(OverlayMenuClicked event)
    {
        if (event.getOverlay() == instructionOverlay &&
            event.getEntry().getOption().equals(InstructionOverlay.RESET_ACTION)) {
            methodHandler.clear();
        }
        if (event.getOverlay() == statisticsOverlay &&
            event.getEntry().getOption().equals(StatisticsOverlay.CLEAR_ACTION)) {
            statistics.clear();
        }
    }

	@Subscribe
	public void onClientTick(ClientTick event)
	{
		if (state.getBank().isOpen() && cachePotions)
		{
			cachePotions = false;
			state.getBank().updatePotionStorage();

			Widget potionStoreItems = client.getWidget(InterfaceID.Bankmain.POTIONSTORE_ITEMS);
			if (potionStoreItems != null && potionStoreVars == null)
			{
				// cache varps to update potions when one is updated
				int[] trigger = potionStoreItems.getVarTransmitTrigger();
				potionStoreVars = new HashSet<>();
				Arrays.stream(trigger).forEach(potionStoreVars::add);
			}
		}
	}

    @Provides
    EasyBlastFurnaceConfig provideConfig(ConfigManager configManager)
    {
        return configManager.getConfig(EasyBlastFurnaceConfig.class);
    }
}
