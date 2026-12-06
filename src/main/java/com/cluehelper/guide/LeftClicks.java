package com.cluehelper.guide;

import com.cluehelper.memory.*;
import com.cluehelper.player.*;
import java.util.*;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.*;

/**
 * What a left click on an item, object or NPC does, Menu Entry Swapper's swaps included. Learned from the hover menu's
 * top entry once the mouse has been over it; before that, the first action.
 * Client thread only.
 */
@Singleton
public final class LeftClicks
{
	private static final String KEY = "leftClicks";
	private static final String ITEM = "item:";
	private static final String WORN = "worn:";
	private static final String WORN_ID = "wornid:";
	private static final int SLOT_ITEM_CHILD = 1;
	private static final String OBJECT = "object:";
	private static final String NPC = "npc:";
	private static final String BANK = "bank:";
	private static final String SPELL = "spell:";
	private static final String CAST_OPTION = "Cast";
	private static final String WITHDRAW_OPTION = "Withdraw";
	/** {@link MenuAction} declares the five options of a kind one after another, first to fifth. */
	private static final Set<MenuAction> NPC_OPTIONS = EnumSet.range(MenuAction.NPC_FIRST_OPTION, MenuAction.NPC_FIFTH_OPTION);
	static final Set<MenuAction> OBJECT_OPTIONS = EnumSet.range(MenuAction.GAME_OBJECT_FIRST_OPTION,
		MenuAction.GAME_OBJECT_FIFTH_OPTION);
	private static final Set<String> WEAR_OPTIONS = Set.of("Wear", "Wield", "Equip", "Hold", "Ride");
	private static final String REMOVE_OPTION = "Remove";
	private static final String OPEN_OPTION = "Open";
	private static final String CLOSE_OPTION = "Close";
	private static final int LEFT_CLICK_OBJECT_OPS = 4;

	@Inject
	Client client;
	/** Kept in the profile, so a hover once is enough for every later session; held until logout, a hop or shutdown. */
	MemorySlot<Learned> remembered;

	@Inject
	void init(MemoryStore memory)
	{
		remembered = memory.slot(KEY, Learned.class, Learned::new);
	}

	/** @return whether the left click learned is new */
	boolean learn(MenuEntry hoverMenuTop)
	{
		String key = key(hoverMenuTop);
		String option = hoverMenuTop.getOption();
		if (key == null || option == null)
		{
			return false;
		}
		return isAssumed(hoverMenuTop, key, option) ? forget(key) : remember(key, option);
	}

	/** The click read from the definition before a hover, which need not be stored. Worn items have none. */
	private boolean isAssumed(MenuEntry entry, String key, String option)
	{
		if (key.startsWith(BANK))
		{
			return option.startsWith(WITHDRAW_OPTION);
		}
		if (key.startsWith(SPELL))
		{
			return option.equals(CAST_OPTION);
		}
		if (key.startsWith(ITEM))
		{
			return option.equals(firstAction(client.getItemDefinition(entry.getItemId()).getInventoryActions()));
		}
		if (key.startsWith(NPC))
		{
			NPCComposition shown = entry.getNpc().getTransformedComposition();
			return shown != null && option.equals(firstAction(shown.getActions()));
		}
		return key.startsWith(OBJECT) && option.equals(firstAction(objectLeftClickActions(shown(entry.getIdentifier()).getActions())));
	}

	/**
	 * Whether a left click on the item does the option, which decides an item's fill. Before a hover, a carried item
	 * left-clicks its first inventory action and a worn one is taken off.
	 */
	boolean does(Container in, int itemId, String option)
	{
		return MenuLabels.picks(item(in, itemId), option);
	}

	/** Before a hover, an object or NPC left-clicks its definition's first action, as a carried item does. */
	public boolean does(TileObject object, String option)
	{
		return MenuLabels.picks(object(object), option);
	}

	boolean does(NPC npc, String option)
	{
		return MenuLabels.picks(npc(npc), option);
	}

	/** Cast, or the landing set with Configure (Camelot Teleport's Seers'), once hovered. */
	boolean doesSpell(int spellWidgetId, String option)
	{
		return MenuLabels.picks(learned().getOrDefault(SPELL + spellWidgetId, CAST_OPTION), option);
	}

	String item(ItemUse use)
	{
		return item(use.getContainer(), use.getItemId());
	}

	private String item(Container in, int itemId)
	{
		if (in != Container.WORN)
		{
			return item(itemId);
		}
		String known = worn(itemId);
		return known != null ? known : REMOVE_OPTION;
	}

	private String item(int itemId)
	{
		String known = carried(itemId);
		return known != null ? known : firstAction(client.getItemDefinition(itemId).getInventoryActions());
	}

	/** The option that puts the item on ("Wear", "Wield"), from its inventory menu; null for an item not worn. */
	String wearOption(int itemId)
	{
		String[] actions = client.getItemDefinition(itemId).getInventoryActions();
		return actions == null ? null : Arrays.stream(actions).filter(Objects::nonNull).filter(WEAR_OPTIONS::contains).findFirst().orElse(null);
	}

	/**
	 * A bank item's left click takes the whole count still needed: it withdraws, not as notes, and the bank's quantity
	 * setting is that count. Withdraw-All counts only when the bank holds no more than is needed.
	 */
	public boolean withdraws(int bankItemId, int needed, int bankStack)
	{
		String known = learned().get(BANK + bankItemId);
		boolean withdrawClick = known == null || known.startsWith(WITHDRAW_OPTION);
		int click = quantityClick(bankStack);
		boolean takesNeeded = click == needed || isFasterByClicking(needed);
		return withdrawClick && client.getVarbitValue(VarbitID.BANK_WITHDRAWNOTES) == 0 && takesNeeded;
	}

	/**
	 * Under five, clicking Withdraw-1 that many times beats right-clicking, choosing Withdraw-X, typing and confirming,
	 * but only while Withdraw-1 is the left click (otherwise every click would need the menu) and the bank's last X isn't
	 * already the count, which makes its own "Withdraw-N" entry one pick away.
	 */
	boolean isFasterByClicking(int count)
	{
		return count < 5 && quantityClick(0) == 1 && count != client.getVarbitValue(VarbitID.BANK_REQUESTEDQUANTITY);
	}

	/** The count the bank's left click withdraws from a stack, by the Quantity setting (1, 5, 10, X, All). */
	private int quantityClick(int bankStack)
	{
		switch (client.getVarbitValue(VarbitID.BANK_QUANTITY_TYPE))
		{
			case 0:
				return 1;
			case 1:
				return 5;
			case 2:
				return 10;
			case 3:
				return client.getVarbitValue(VarbitID.BANK_REQUESTEDQUANTITY);
			default:
				return bankStack;
		}
	}

	public String object(TileObject object)
	{
		ObjectComposition shown = shown(object.getId());
		String known = learned().get(OBJECT + shown.getId());
		if (known != null)
		{
			return known;
		}
		return firstAction(objectLeftClickActions(shown.getActions()));
	}

	/** An ornate jewellery box's left click becomes the place it just sent the player to. */
	void learnBoxUsed(Set<Integer> boxIds, String destination)
	{
		boxIds.forEach(id -> remember(OBJECT + shown(id).getId(), destination));
	}

	/**
	 * Someone opened it already, so a click that would open it goes on through it ("Go-down" on an open trapdoor), unless
	 * the click shuts it.
	 */
	boolean goesThroughOpened(int objectId, String click, String stepClick)
	{
		return OPEN_OPTION.equalsIgnoreCase(stepClick) && !CLOSE_OPTION.equalsIgnoreCase(MenuLabels.normalise(click))
			&& !Widgets.hasAction(shown(objectId).getActions(), OPEN_OPTION);
	}

	/** Whether its shown form lists the option at all: an open trapdoor no longer offers "Open". */
	public boolean offers(TileObject object, String option)
	{
		return Widgets.hasAction(shown(object.getId()).getActions(), option);
	}

	/** A multiloc whose form shown now lacks the option: a Dorgesh-Kaan lamp that isn't broken for this player. */
	boolean isShownWithout(TileObject object, String option)
	{
		return changesForm(object) && !offers(object, option);
	}

	/** A multiloc: what it shows, and offers, depends on the player's varbits. */
	boolean changesForm(TileObject object)
	{
		return client.getObjectDefinition(object.getId()).getImpostorIds() != null;
	}

	/** Learned from the hover menu, else the NPC's first option. */
	String npc(NPC npc)
	{
		String known = learned().get(NPC + npc.getId());
		if (known != null)
		{
			return known;
		}
		NPCComposition definition = npc.getTransformedComposition();
		return definition == null ? null : firstAction(definition.getActions());
	}

	private String carried(int itemId)
	{
		return learned().get(ITEM + itemId);
	}

	/**
	 * Worn items' options carry only the item name as the target, and a left click Menu Entry Swapper put on top (the Max
	 * cape's "Home") carries neither, so the slot's item id is the fallback key.
	 */
	private String worn(int itemId)
	{
		String byName = learned().get(WORN + MenuLabels.normalise(client.getItemDefinition(itemId).getName()));
		return byName != null ? byName : learned().get(WORN_ID + itemId);
	}

	/**
	 * A multiloc's own definition has no actions: its shown form's do, and each form clicks differently (a trapdoor opens
	 * on one form and goes down on the next), so left clicks are learned per shown form.
	 */
	private ObjectComposition shown(int objectId)
	{
		return shownForm(client.getObjectDefinition(objectId));
	}

	/**
	 * The form a multiloc shows now, picked by the player's varbits (the house settings put the jewellery box's and
	 * nexus' left-click destination on it); the definition itself when it has one form, or shows none.
	 */
	public static ObjectComposition shownForm(ObjectComposition placed)
	{
		ObjectComposition impostor = placed.getImpostorIds() == null ? null : placed.getImpostor();
		return impostor != null ? impostor : placed;
	}

	/** An object's fifth option sits below Walk here (the Tarn's Lair pillars, its search walls): never a left click. */
	private static String[] objectLeftClickActions(String[] actions)
	{
		return actions == null ? null : Arrays.copyOf(actions, Math.min(actions.length, LEFT_CLICK_OBJECT_OPS));
	}

	private static String firstAction(String[] actions)
	{
		return actions == null ? null : Arrays.stream(actions).filter(Objects::nonNull).findFirst().orElse(null);
	}

	private String key(MenuEntry entry)
	{
		Widget widget = entry.getWidget();
		int group = widget == null ? -1 : WidgetUtil.componentToInterface(widget.getId());
		if (group == InterfaceID.INVENTORY && entry.getItemId() > 0)
		{
			return ITEM + entry.getItemId();
		}
		if (group == InterfaceID.MAGIC_SPELLBOOK)
		{
			return SPELL + widget.getId();
		}
		if (group == InterfaceID.BANKMAIN && entry.getItemId() > 0)
		{
			return BANK + entry.getItemId();
		}
		if (group == InterfaceID.WORNITEMS && entry.getTarget() != null && !entry.getTarget().isEmpty())
		{
			return WORN + MenuLabels.normalise(entry.getTarget());
		}
		if (group == InterfaceID.WORNITEMS)
		{
			int slotItem = slotItem(widget);
			return slotItem > 0 ? WORN_ID + slotItem : null;
		}
		if (NPC_OPTIONS.contains(entry.getType()) && entry.getNpc() != null)
		{
			return NPC + entry.getNpc().getId();
		}
		return OBJECT_OPTIONS.contains(entry.getType()) ? OBJECT + shown(entry.getIdentifier()).getId() : null;
	}

	/** The item a menu entry's widget shows; a worn slot holds it on a child. */
	static int itemOn(Widget widget)
	{
		return WidgetUtil.componentToInterface(widget.getId()) == InterfaceID.WORNITEMS ? slotItem(widget) : widget.getItemId();
	}

	private static int slotItem(Widget slot)
	{
		if (slot.getItemId() > 0)
		{
			return slot.getItemId();
		}
		Widget item = slot.getChild(SLOT_ITEM_CHILD);
		return item == null ? -1 : item.getItemId();
	}

	private Map<String, String> learned()
	{
		return remembered.get().clicks;
	}

	/** @return whether the left click is new */
	private boolean remember(String key, String option)
	{
		if (option.equals(learned().get(key)))
		{
			return false;
		}
		Learned next = remembered.get().copy();
		next.clicks.put(key, option);
		remembered.hold(next);
		return true;
	}

	/** @return whether a stored left click is gone: the click is back to the definition's */
	private boolean forget(String key)
	{
		if (!learned().containsKey(key))
		{
			return false;
		}
		Learned next = remembered.get().copy();
		next.clicks.remove(key);
		remembered.hold(next);
		return true;
	}

	/** Only clicks other than the definition's are stored: a profile keeps every hover. */
	static final class Learned
	{
		Map<String, String> clicks = new HashMap<>();

		Learned copy()
		{
			Learned copy = new Learned();
			copy.clicks = new HashMap<>(clicks);
			return copy;
		}
	}
}
