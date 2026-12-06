package com.cluehelper.memory;

import com.cluehelper.player.*;
import java.util.*;
import javax.inject.*;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;

/**
 * The bank, potion storage, group storage and huntsman's kit as last seen. Client thread, except the getters. Saved to the profile only
 * when the bank closes, the kit is seen outside the bank, and at logout: each save costs about 1 ms on the client thread
 * and a bank visit fires one event per withdraw.
 */
@Slf4j
@Singleton
public class BankMemory
{
	private static final String BANK_KEY = "bank";
	private static final String GROUP_STORAGE_KEY = "groupStorage";
	private static final String PIN_KEY = "bankPin";
	private static final String KIT_KEY = "huntsmansKit";
	private static final int NO_PLACEHOLDER = -1;
	private static final int NO_NOTE = -1;
	private static final String DEPOSIT = "Deposit";
	private static final int[] POTION_STORE_LISTS = {EnumID.POTIONSTORE_POTIONS, EnumID.POTIONSTORE_UNFINISHED_POTIONS};

	final Client client;
	final MemorySlot<Seen> storedBank;
	final MemorySlot<Seen> storedGroup;
	final MemorySlot<Pin> pin;
	final MemorySlot<Seen> storedKit;
	final Map<Integer, Boolean> placeholders = new HashMap<>();
	final LateDeposits lateDeposits = new LateDeposits();
	final GroupEdit groupEdit = new GroupEdit();
	/**
	 * Potion storage, as whole potions of the dose it hands out. Only its own scripts know the doses; they answer from
	 * login on, so it is read again then and whenever its vial count changes, which every deposit and withdraw does.
	 */
	volatile Map<Integer, Integer> potionStore = Map.of();
	boolean potionStoreStale = true;

	/** The PIN is asked once per login: a bank or PIN screen seen since then means it's done. */
	volatile boolean pinDoneThisSession;
	/** Changes whenever the remembered contents or the PIN state change, so a plan can tell it is stale. */
	@Getter
	volatile long version;
	/** Tracked from the bank's own load and close events: the bank widget can outlive a closed bank. */
	@Getter
	volatile boolean bankOpen;

	@Inject
	BankMemory(Client client, MemoryStore memory)
	{
		this.client = client;
		this.storedBank = memory.slot(BANK_KEY, Seen.class, () -> null);
		this.storedGroup = memory.slot(GROUP_STORAGE_KEY, Seen.class, () -> null);
		this.pin = memory.slot(PIN_KEY, Pin.class, Pin::new);
		this.storedKit = memory.slot(KIT_KEY, Seen.class, () -> null);
	}

	/**
	 * Client thread. The bank's load event is missed when it was opened before the plugin started, and its close event
	 * when it was closed while the plugin was off; its PIN was done to open it.
	 */
	public void start()
	{
		Widget bank = client.getWidget(InterfaceID.Bankmain.UNIVERSE);
		bankOpen = bank != null && !bank.isHidden();
		pinDoneThisSession |= bankOpen;
		version++;
	}

	/** Null when this profile has never opened it. Any thread. */
	public Seen getBank()
	{
		return storedBank.get();
	}

	/** Null when never seen or not a group account. Any thread. */
	public Seen getGroupStorage()
	{
		return storedGroup.get();
	}

	/** The huntsman's kit's traps and tools, as last sent when it was opened; null when never. Any thread. */
	public Seen getKit()
	{
		return storedKit.get();
	}

	/**
	 * These items plus the huntsman's kit's contents when the kit is among them: a carried kit's traps count as carried, a
	 * banked kit's as banked.
	 */
	public Map<Integer, Integer> withKit(Map<Integer, Integer> items)
	{
		Seen kit = items.containsKey(ItemID.HUNTSMANS_KIT) ? getKit() : null;
		if (kit == null)
		{
			return items;
		}
		Map<Integer, Integer> all = new HashMap<>(items);
		kit.items.forEach((id, quantity) -> all.merge(id, quantity, Integer::sum));
		return all;
	}

	/** These banked items plus what potion storage holds, which a withdraw from the bank takes as well. */
	public Map<Integer, Integer> withPotionStore(Map<Integer, Integer> banked)
	{
		Map<Integer, Integer> all = new HashMap<>(banked);
		potionStore.forEach((id, quantity) -> all.merge(id, quantity, Integer::sum));
		return all;
	}

	/** Whether the item is only in the huntsman's kit, not loose in the bank: the kit is withdrawn for it. */
	public boolean onlyInBankedKit(int itemId)
	{
		Seen bank = getBank();
		Seen kit = getKit();
		return bank != null && kit != null && bank.items.containsKey(ItemID.HUNTSMANS_KIT) && !bank.items.containsKey(itemId)
			&& kit.items.containsKey(itemId);
	}

	public boolean isPinPending()
	{
		return pin.get().seen && !pinDoneThisSession;
	}

	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (event.getContainerId() == InventoryID.INV || event.getContainerId() == InventoryID.WORN)
		{
			lateDeposits.onCarried(carried(), client.getTickCount());
			Seen savedGroup = event.getContainerId() == InventoryID.INV ? groupEdit.savedBy(seen(event.getItemContainer()).items) : null;
			if (savedGroup != null)
			{
				storedGroup.hold(savedGroup);
				version++;
			}
		}
		else if (event.getContainerId() == InventoryID.BANK)
		{
			lateDeposits.onBankSeen(client.getTickCount());
			storedBank.hold(seen(event.getItemContainer()));
			pinDoneThisSession = true;
			version++;
		}
		else if (event.getContainerId() == InventoryID.INV_GROUP_TEMP && AccountType.of(client.getVarbitValue(VarbitID.IRONMAN)).isGroup())
		{
			if (client.getVarbitValue(VarbitID.GIM_SHARED_BANK_HASEDITED) == 1)
			{
				groupEdit.onEditedStorage(seen(event.getItemContainer()));
			}
			else
			{
				storedGroup.hold(seen(event.getItemContainer()));
				version++;
			}
		}
		else if (event.getContainerId() == InventoryID.INV_PLAYER_TEMP)
		{
			groupEdit.onEditedInventory(seen(event.getItemContainer()).items);
		}
		else if (event.getContainerId() == InventoryID.HUNTSMANS_KIT)
		{
			storedKit.hold(seen(event.getItemContainer()));
			version++;
			if (!bankOpen)
			{
				save();
			}
		}
	}

	public void onVarbitChanged(VarbitChanged event)
	{
		if (event.getVarpId() == VarPlayerID.POTIONSTORE_VIALS)
		{
			potionStoreStale = true;
		}
	}

	public void onWidgetLoaded(WidgetLoaded event)
	{
		if (event.getGroupId() == InterfaceID.BANKPIN_KEYPAD && !pin.get().seen)
		{
			Pin seen = new Pin();
			seen.seen = true;
			pin.set(seen);
			version++;
		}
		else if (event.getGroupId() == InterfaceID.BANKMAIN)
		{
			bankOpen = true;
			lateDeposits.onCarried(carried(), client.getTickCount());
		}
	}

	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		String option = Text.removeTags(event.getMenuOption());
		if (bankOpen && option != null && option.regionMatches(true, 0, DEPOSIT, 0, DEPOSIT.length()))
		{
			lateDeposits.onDepositClicked(client.getTickCount());
		}
	}

	/** Call before the planner's tick, so the plan never sees an unconfirmed deposit as missing. */
	public void onGameTick()
	{
		if (potionStoreStale)
		{
			readPotionStore();
		}
		Map<Integer, Integer> deposited = lateDeposits.onTick();
		Seen bank = getBank();
		if (deposited.isEmpty() || bank == null)
		{
			return;
		}
		Seen updated = new Seen();
		updated.items = new HashMap<>(bank.items);
		deposited.forEach((id, quantity) -> updated.items.merge(id, quantity, Integer::sum));
		storedBank.hold(updated);
		version++;
		if (!bankOpen)
		{
			save();
		}
		log.debug("deposits without a bank update: {}", deposited);
	}

	public void onWidgetClosed(WidgetClosed event)
	{
		if (event.getGroupId() == InterfaceID.BANKMAIN)
		{
			bankOpen = false;
			save();
		}
		else if (event.getGroupId() == InterfaceID.BANKPIN_KEYPAD)
		{
			pinDoneThisSession = true;
			version++;
		}
	}

	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGGED_IN)
		{
			potionStoreStale = true;
		}
		else if (event.getGameState() == GameState.LOGIN_SCREEN || event.getGameState() == GameState.HOPPING)
		{
			save();
			bankOpen = false;
			pinDoneThisSession = false;
			version++;
		}
	}

	/** On {@code RuneScapeProfileChanged}, after the store reloads and drops the held contents of the old profile. */
	public void onProfileChanged()
	{
		version++;
	}

	private void save()
	{
		storedBank.saveHeld();
		storedGroup.saveHeld();
		storedKit.saveHeld();
	}

	private void readPotionStore()
	{
		potionStoreStale = false;
		Map<Integer, Integer> potions = new HashMap<>();
		for (int list : POTION_STORE_LISTS)
		{
			for (int potion : client.getEnum(list).getIntVals())
			{
				int doses = scriptAnswer(ScriptID.POTIONSTORE_DOSES, potion);
				int perWithdraw = scriptAnswer(ScriptID.POTIONSTORE_WITHDRAW_DOSES, potion);
				if (perWithdraw > 0 && doses >= perWithdraw)
				{
					potions.put(client.getEnum(potion).getIntValue(perWithdraw), doses / perWithdraw);
				}
			}
		}
		if (!potions.equals(potionStore))
		{
			potionStore = Map.copyOf(potions);
			version++;
		}
	}

	private int scriptAnswer(int script, int argument)
	{
		client.runScript(script, argument);
		return client.getIntStack()[0];
	}

	/** Placeholders arrive as quantity 1 under a placeholder id, so they are told apart by definition. */
	private Seen seen(ItemContainer container)
	{
		Seen seen = new Seen();
		if (container != null)
		{
			for (Item item : container.getItems())
			{
				if (PlayerSnapshot.isRealItem(item) && !isPlaceholder(item.getId()))
				{
					seen.items.merge(item.getId(), item.getQuantity(), Integer::sum);
				}
			}
		}
		return seen;
	}

	/** Notes count as the items they stand for, as a deposit puts them in the bank. */
	private Map<Integer, Integer> carried()
	{
		Map<Integer, Integer> carried = new HashMap<>();
		for (int containerId : new int[]{InventoryID.INV, InventoryID.WORN})
		{
			ItemContainer container = client.getItemContainer(containerId);
			if (container == null)
			{
				continue;
			}
			for (Item item : container.getItems())
			{
				if (PlayerSnapshot.isRealItem(item))
				{
					carried.merge(unnoted(item.getId()), item.getQuantity(), Integer::sum);
				}
			}
		}
		return carried;
	}

	private int unnoted(int id)
	{
		ItemComposition item = client.getItemDefinition(id);
		return item.getNote() != NO_NOTE ? item.getLinkedNoteId() : id;
	}

	private boolean isPlaceholder(int id)
	{
		return placeholders.computeIfAbsent(id, i -> client.getItemDefinition(i).getPlaceholderTemplateId() != NO_PLACEHOLDER);
	}

	public static final class Seen
	{
		public Map<Integer, Integer> items = new HashMap<>();
	}

	static final class Pin
	{
		boolean seen;
	}

	/**
	 * An open edit of group storage: the game shows the edited storage and inventory in their own containers, and saving
	 * puts the edited inventory into the real one without sending storage again, so the save is that inventory arriving.
	 */
	static final class GroupEdit
	{
		/** Inventory changes that are not the save before the edit counts as abandoned. */
		static final int ABANDONED_AFTER = 2;

		Seen storage;
		Map<Integer, Integer> inventory;
		int otherChanges;

		void onEditedStorage(Seen edited)
		{
			storage = edited;
		}

		void onEditedInventory(Map<Integer, Integer> edited)
		{
			inventory = edited;
			otherChanges = 0;
		}

		/** The edited storage when this real inventory is the save; null otherwise. */
		Seen savedBy(Map<Integer, Integer> realInventory)
		{
			if (storage == null || inventory == null)
			{
				return null;
			}
			Seen saved = realInventory.equals(inventory) ? storage : null;
			if (saved != null || ++otherChanges >= ABANDONED_AFTER)
			{
				storage = null;
				inventory = null;
			}
			return saved;
		}
	}

	/**
	 * Items that left the inventory or equipment right after a Deposit click, held until the bank's own update confirms
	 * them. Walking off on the next tick closes the bank before that update arrives, so ticks without one mean the items
	 * went in anyway.
	 */
	static final class LateDeposits
	{
		/** The server carries out a click on the next tick, and the walk-off can close the bank on that same tick. */
		static final int DEPOSIT_TICKS = 2;
		/**
		 * The bank's update comes in the same server cycle as the inventory's, before the next game tick; BankMemory runs
		 * before the planner on that tick, so the plan never sees the item missing.
		 */
		private static final int CONFIRM_TICKS = 1;
		private static final int NEVER = Integer.MIN_VALUE;

		Map<Integer, Integer> carried = Map.of();
		final Map<Integer, Integer> pending = new HashMap<>();
		int clickTick = NEVER;
		int bankSeenTick = NEVER;
		int ticksWaited;

		void onDepositClicked(int tick)
		{
			clickTick = tick;
		}

		/** @param now the inventory and equipment together, unnoted, after any change to either */
		void onCarried(Map<Integer, Integer> now, int tick)
		{
			boolean bankAlreadySeen = tick == bankSeenTick;
			if (clickTick != NEVER && tick - clickTick <= DEPOSIT_TICKS && !bankAlreadySeen)
			{
				carried.forEach((id, before) -> {
					int gone = before - now.getOrDefault(id, 0);
					if (gone > 0)
					{
						pending.merge(id, gone, Integer::sum);
					}
				});
			}
			carried = Map.copyOf(now);
		}

		/** The bank's own update holds whatever was deposited this tick, whichever of the two updates came first. */
		void onBankSeen(int tick)
		{
			bankSeenTick = tick;
			pending.clear();
			ticksWaited = 0;
		}

		/** Each game tick: the deposits no bank update confirmed in time, returned once; empty otherwise. */
		Map<Integer, Integer> onTick()
		{
			if (pending.isEmpty() || ++ticksWaited < CONFIRM_TICKS)
			{
				return Map.of();
			}
			Map<Integer, Integer> unconfirmed = Map.copyOf(pending);
			pending.clear();
			ticksWaited = 0;
			return unconfirmed;
		}
	}
}
