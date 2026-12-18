package com.toofifty.easyblastfurnace.utils;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.toofifty.easyblastfurnace.EasyBlastFurnaceConfig;
import com.toofifty.easyblastfurnace.EasyBlastFurnacePlugin;
import com.toofifty.easyblastfurnace.methods.*;
import com.toofifty.easyblastfurnace.overlays.ItemStepOverlay;
import com.toofifty.easyblastfurnace.state.BlastFurnaceState;
import com.toofifty.easyblastfurnace.steps.BankItemStep;
import com.toofifty.easyblastfurnace.steps.ItemStep;
import com.toofifty.easyblastfurnace.steps.MethodStep;
import com.toofifty.easyblastfurnace.steps.ObjectStep;
import com.toofifty.easyblastfurnace.steps.TileStep;
import com.toofifty.easyblastfurnace.steps.WidgetStep;
import java.util.Objects;
import lombok.Getter;
import net.runelite.api.MenuAction;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ItemID;

@Singleton
public class MethodHandler
{

    @Inject
    private EasyBlastFurnaceConfig easyBlastFurnaceConfig;

    @Inject
    private BlastFurnaceState state;

    private final DrinkPotionMethod drinkPotionMethod = new DrinkPotionMethod();

    @Getter
    private Method method;

    @Getter
    private MethodStep[] steps;

    @Getter
    private boolean targetClicked = false;

    public void next()
    {
        if (method == null) return;
        if (!state.getPlayer().isOnBlastFurnaceWorld()) return;
        ItemStepOverlay.currentWidgetItem = null;

        String prevTooltip = (steps != null && steps.length > 0) ? steps[0].getTooltip() : null;
        Class<?> prevClass = (steps != null && steps.length > 0) ? steps[0].getClass() : null;

        steps = drinkPotionMethod.next(state);
        if (steps == null) steps = method.next(state);

        String nextTooltip = (steps != null && steps.length > 0) ? steps[0].getTooltip() : null;
        Class<?> nextClass = (steps != null && steps.length > 0) ? steps[0].getClass() : null;

        if (!Objects.equals(prevTooltip, nextTooltip) || prevClass != nextClass)
        {
            targetClicked = false;
        }
    }

    public void clear()
    {
        method = null;
        steps = null;
        targetClicked = false;
    }

    public void onTargetMenuClicked(MenuOptionClicked event)
    {
        if (steps == null || steps.length == 0) return;

        MenuAction action = event.getMenuAction();
        if (action == MenuAction.CANCEL
            || action == MenuAction.EXAMINE_OBJECT
            || action == MenuAction.EXAMINE_ITEM
            || action == MenuAction.EXAMINE_ITEM_GROUND
            || action == MenuAction.EXAMINE_NPC)
        {
            return;
        }

        MethodStep current = steps[0];
        if (current instanceof ObjectStep)
        {
            ObjectStep objectStep = (ObjectStep) current;
            if (event.getId() == objectStep.getObjectId()
                || (objectStep.getObjectId() == EasyBlastFurnacePlugin.BAR_DISPENSER
                    && event.getParam1() == InterfaceID.Skillmulti.A))
            {
                targetClicked = true;
            }
        }
        else if (current instanceof ItemStep)
        {
            int clickedItem = event.getItemId();
            for (int itemId : ((ItemStep) current).getItemIds())
            {
                if (clickedItem == itemId)
                {
                    targetClicked = true;
                    return;
                }
            }
        }
        else if (current instanceof BankItemStep)
        {
            int clickedItem = event.getItemId();
            for (int itemId : ((BankItemStep) current).getItemIds())
            {
                if (clickedItem == itemId)
                {
                    targetClicked = true;
                    return;
                }
            }
        }
        else if (current instanceof WidgetStep)
        {
            if (event.getParam1() == ((WidgetStep) current).getPackedWidgetId())
            {
                targetClicked = true;
            }
        }
        else if (current instanceof TileStep)
        {
            if (event.getMenuAction() == MenuAction.WALK)
            {
                targetClicked = true;
            }
        }
    }

    public MethodStep getNextPredictedStep()
    {
        if (steps == null || steps.length == 0 || method == null)
        {
            return null;
        }

        MethodStep current = steps[0];

        if (steps.length > 1 && !(current instanceof ObjectStep
            && ((ObjectStep) current).getObjectId() == EasyBlastFurnacePlugin.BAR_DISPENSER))
        {
            return steps[1];
        }

        if (current instanceof ObjectStep)
        {
            int objectId = ((ObjectStep) current).getObjectId();
            if (objectId == EasyBlastFurnacePlugin.CONVEYOR_BELT)
            {
                return predictAfterConveyorBelt();
            }
            if (objectId == EasyBlastFurnacePlugin.BAR_DISPENSER)
            {
                if (!state.getEquipment().hasIceGlovesEffect()
                    && state.getInventory().has(Equipment.ICE_GLOVES.items))
                {
                    return new ItemStep(Strings.EQUIP_ICE_OR_SMITHS_GLOVES, Equipment.ICE_GLOVES.items);
                }
                return new ObjectStep(Strings.OPEN_BANK, EasyBlastFurnacePlugin.BANK_CHEST);
            }
            if (objectId == EasyBlastFurnacePlugin.BANK_CHEST)
            {
                if (state.getInventory().has(BarsOres.getAllIds()) && !state.getConfig().useDepositInventory())
                {
                    return new ItemStep(Strings.DEPOSIT_BARS_AND_ORES, BarsOres.getAllIds());
                }
                if (usesCoalBag() && Equipment.hasCoalBag(state) && state.getCoalBag().isEmpty()
                    && !state.getConfig().useDepositInventory())
                {
                    return new ItemStep(Strings.FILL_COAL_BAG, ItemID.COAL_BAG, ItemID.COAL_BAG_OPEN);
                }
            }
            return null;
        }

        if (current instanceof ItemStep)
        {
            String tooltip = current.getTooltip();
            if (Strings.EMPTY_COAL_BAG.equals(tooltip))
            {
                return new ObjectStep(Strings.PUT_ORE_ONTO_CONVEYOR_BELT, EasyBlastFurnacePlugin.CONVEYOR_BELT);
            }
            if (Strings.FILL_COAL_BAG.equals(tooltip) || Strings.REFILL_COAL_BAG.equals(tooltip))
            {
                if (state.getBank().isOpen())
                {
                    if (state.getConfig().useDepositInventory() || state.getInventory().has(BarsOres.getAllIds()))
                    {
                        return new ObjectStep(Strings.PUT_ORE_ONTO_CONVEYOR_BELT, EasyBlastFurnacePlugin.CONVEYOR_BELT);
                    }
                    return null;
                }
                return new ObjectStep(Strings.OPEN_BANK, EasyBlastFurnacePlugin.BANK_CHEST);
            }
            if (Strings.EQUIP_GOLDSMITH_GAUNTLETS.equals(tooltip)
                || Strings.EQUIP_ICE_OR_SMITHS_GLOVES.equals(tooltip)
                || Strings.EQUIP_SKILLING_CAPE.equals(tooltip))
            {
                if (state.getInventory().has(BarsOres.getAllIds()))
                {
                    return new ObjectStep(Strings.PUT_ORE_ONTO_CONVEYOR_BELT, EasyBlastFurnacePlugin.CONVEYOR_BELT);
                }
                if (furnaceHasAnyBar())
                {
                    return new ObjectStep(Strings.COLLECT_BARS, EasyBlastFurnacePlugin.BAR_DISPENSER);
                }
            }
            return null;
        }

        if (current instanceof BankItemStep)
        {
            if (usesCoalBag() && Equipment.hasCoalBag(state) && !state.getCoalBag().isFull()
                && state.getConfig().useDepositInventory())
            {
                return new ItemStep(Strings.FILL_COAL_BAG, ItemID.COAL_BAG, ItemID.COAL_BAG_OPEN);
            }
            return new ObjectStep(Strings.PUT_ORE_ONTO_CONVEYOR_BELT, EasyBlastFurnacePlugin.CONVEYOR_BELT);
        }

        if (current instanceof TileStep)
        {
            return new ObjectStep(Strings.COLLECT_BARS, EasyBlastFurnacePlugin.BAR_DISPENSER);
        }

        return null;
    }

    private MethodStep predictAfterConveyorBelt()
    {
        boolean maxCoalIsThirtySix = state.getEquipment().equipped(Equipment.SKILLING_CAPE.items);
        if (usesCoalBag() && Equipment.hasCoalBag(state)
            && (state.getCoalBag().isFull() || (!state.getCoalBag().isEmpty() && maxCoalIsThirtySix)))
        {
            return new ItemStep(Strings.EMPTY_COAL_BAG, ItemID.COAL_BAG, ItemID.COAL_BAG_OPEN);
        }

        if (!state.getConfig().tickPerfectMethod())
        {
            if (method instanceof MetalBarMethod)
            {
                MetalBarMethod metal = (MetalBarMethod) method;
                boolean furnaceHasOre = state.getFurnace().has(metal.oreItem()) || state.getInventory().has(metal.oreItem());
                if (furnaceHasOre)
                {
                    return new TileStep(Strings.WAIT_FOR_BARS, EasyBlastFurnacePlugin.PICKUP_POSITION);
                }
                return new ObjectStep(Strings.OPEN_BANK, EasyBlastFurnacePlugin.BANK_CHEST);
            }
            return new TileStep(Strings.WAIT_FOR_BARS, EasyBlastFurnacePlugin.PICKUP_POSITION);
        }

        if (furnaceHasAnyBar())
        {
            return new TileStep(Strings.GO_TO_DISPENSER, EasyBlastFurnacePlugin.PICKUP_POSITION);
        }

        return new ObjectStep(Strings.OPEN_BANK, EasyBlastFurnacePlugin.BANK_CHEST);
    }

    private boolean usesCoalBag()
    {
        return method instanceof MetalBarMethod
            || method instanceof GoldHybridMethod
            || method instanceof SilverHybridMethod;
    }

    private boolean furnaceHasAnyBar()
    {
        return state.getFurnace().has(
            ItemID.BRONZE_BAR, ItemID.IRON_BAR, ItemID.SILVER_BAR,
            ItemID.STEEL_BAR, ItemID.GOLD_BAR, ItemID.MITHRIL_BAR,
            ItemID.ADAMANTITE_BAR, ItemID.RUNITE_BAR
        );
    }

    private boolean inInventory(int itemId)
    {
        return state.getInventory().has(itemId);
    }

    private Method getMethodFromInventory()
    {
        // ensure method doesn't reset after gold/metal has been removed from inventory
        if (method instanceof GoldHybridMethod) return null;
		if (method instanceof SilverHybridMethod) return null;

        if (inInventory(ItemID.GOLD_ORE) ||
			(method instanceof GoldBarMethod && !inInventory(ItemID.SILVER_ORE))) {

            if (inInventory(ItemID.MITHRIL_ORE) ||
                method instanceof MithrilBarMethod)
                return new MithrilGoldHybridMethod();

            if (inInventory(ItemID.ADAMANTITE_ORE) ||
                method instanceof AdamantiteBarMethod)
                return new AdamantiteGoldHybridMethod();

            if (inInventory(ItemID.RUNITE_ORE) ||
                method instanceof RuniteBarMethod)
                return new RuniteGoldHybridMethod();

            return new GoldBarMethod();
        }

		if (inInventory(ItemID.SILVER_ORE) ||
				method instanceof SilverBarMethod) {

			if (inInventory(ItemID.MITHRIL_ORE) ||
					method instanceof MithrilBarMethod)
				return new MithrilSilverHybridMethod();

			if (inInventory(ItemID.ADAMANTITE_ORE) ||
					method instanceof AdamantiteBarMethod)
				return new AdamantiteSilverHybridMethod();

			if (inInventory(ItemID.RUNITE_ORE) ||
					method instanceof RuniteBarMethod)
				return new RuniteSilverHybridMethod();

			return new SilverBarMethod();
		}

        if (inInventory(ItemID.IRON_ORE)) return new SteelBarMethod();
        if (inInventory(ItemID.MITHRIL_ORE)) return new MithrilBarMethod();
        if (inInventory(ItemID.ADAMANTITE_ORE)) return new AdamantiteBarMethod();
        if (inInventory(ItemID.RUNITE_ORE)) return new RuniteBarMethod();

        return null;
    }

    public void setMethodFromInventory()
    {
        Method method = getMethodFromInventory();
        if (method == null ||
            (this.method != null && this.method.getClass().isInstance(method)))
            return;

        clear();
        this.method = method;
    }
}
