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
	private static final Set<MenuAction> NPC_OPTIONS = EnumSet.of(MenuAction.NPC_FIRST_OPTION, MenuAction.NPC_SECOND_OPTION,
		MenuAction.NPC_THIRD_OPTION, MenuAction.NPC_FOURTH_OPTION, MenuAction.NPC_FIFTH_OPTION);
	static final Set<MenuAction> OBJECT_OPTIONS = EnumSet.of(MenuAction.GAME_OBJECT_FIRST_OPTION,
		MenuAction.GAME_OBJECT_SECOND_OPTION, MenuAction.GAME_OBJECT_THIRD_OPTION, MenuAction.GAME_OBJECT_FOURTH_OPTION,
		MenuAction.GAME_OBJECT_FIFTH_OPTION);
	private static final Set<String> WEAR_OPTIONS = Set.of("Wear", "Wield", "Equip", "Hold", "Ride");
	private static final String USE_OPTION = "Use";
	private static final String REMOVE_OPTION = "Remove";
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
		return isAssumed(hoverMenuTop, key, option) ? rememberAssumed(key) : remember(key, option);
	}

	/** The click a reader assumes before a hover, which need not be stored. Worn items have none. */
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

	String swappedOrLearned(ItemUse use)
	{
		return use.getContainer() == Container.WORN ? worn(use.getItemId()) : carried(use.getItemId());
	}

	/** Before a hover, a carried item no swap applies to left-clicks its first inventory action. */
	String item(ItemUse use)
	{
		return use.getContainer() == Container.WORN ? worn(use.getItemId()) : item(use.getItemId());
	}

	String item(int itemId)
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

	boolean wears(int itemId)
	{
		String click = item(itemId);
		return click != null && WEAR_OPTIONS.contains(click);
	}

	/** A worn item's left click takes it off, as it does unless a swap or the item itself says otherwise. */
	boolean removes(int wornItemId)
	{
		String click = worn(wornItemId);
		return click == null || REMOVE_OPTION.equalsIgnoreCase(MenuLabels.normalise(click));
	}

	/** A task's item does the act on a left click when it is put on or used on another (a tinderbox, a herb). */
	boolean wearsOrUses(int itemId)
	{
		String click = item(itemId);
		return click != null && (WEAR_OPTIONS.contains(click) || USE_OPTION.equals(click));
	}

	/** A spell's left click: Cast, or the landing set with Configure, once hovered. */
	String spell(int spellWidgetId)
	{
		return learned().getOrDefault(SPELL + spellWidgetId, CAST_OPTION);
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
	public boolean isFasterByClicking(int count)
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

	/** Its left click was seen on a hover, not guessed from its definition. */
	boolean isLearned(TileObject object)
	{
		int shownId = shown(object.getId()).getId();
		return learned().containsKey(OBJECT + shownId) || remembered.get().assumedObjects.contains(shownId);
	}

	boolean isLearned(NPC npc)
	{
		return learned().containsKey(NPC + npc.getId()) || remembered.get().assumedNpcs.contains(npc.getId());
	}

	/** Whether its shown form lists the option at all: an open trapdoor no longer offers "Open". */
	boolean offers(TileObject object, String option)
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

	public boolean isLeftClick(TileObject object, String option)
	{
		String click = object(object);
		return click != null && click.equalsIgnoreCase(option);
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
		Integer id = id(key);
		if (id != null)
		{
			assumedIds(next, key).remove(id);
		}
		remembered.hold(next);
		return true;
	}

	/** @return whether the left click is new: a stored one gone, or an object or NPC now known to click as assumed */
	private boolean rememberAssumed(String key)
	{
		Learned now = remembered.get();
		Integer id = id(key);
		boolean newlyKnown = id != null && !assumedIds(now, key).contains(id);
		if (!now.clicks.containsKey(key) && !newlyKnown)
		{
			return false;
		}
		Learned next = now.copy();
		next.clicks.remove(key);
		if (id != null)
		{
			assumedIds(next, key).add(id);
		}
		remembered.hold(next);
		return true;
	}

	/** Where an object or NPC whose click is the assumed one is kept. */
	private static Set<Integer> assumedIds(Learned learned, String key)
	{
		return key.startsWith(OBJECT) ? learned.assumedObjects : learned.assumedNpcs;
	}

	/** An object's or NPC's id; null for any other kind. */
	private static Integer id(String key)
	{
		return key.startsWith(OBJECT) || key.startsWith(NPC) ? Integer.valueOf(key.substring(key.indexOf(':') + 1)) : null;
	}

	/** Only clicks other than the assumed one are stored in full: a profile keeps every hover. */
	static final class Learned
	{
		Map<String, String> clicks = new HashMap<>();
		/** Hovered, and clicking their first option: known, unlike one never hovered. */
		Set<Integer> assumedObjects = new HashSet<>();
		Set<Integer> assumedNpcs = new HashSet<>();

		Learned copy()
		{
			Learned copy = new Learned();
			copy.clicks = new HashMap<>(clicks);
			copy.assumedObjects = new HashSet<>(assumedObjects);
			copy.assumedNpcs = new HashSet<>(assumedNpcs);
			return copy;
		}
	}
}
