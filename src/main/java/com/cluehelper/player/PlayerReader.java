package com.cluehelper.player;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Area;
import com.cluehelper.step.StepWatcher;
import java.util.*;
import java.util.stream.*;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.coords.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.eventbus.*;
import net.runelite.client.events.RuneScapeProfileChanged;

/** Reads the player from the client once a tick. Nothing else in the plugin asks the client about the player. */
@Singleton
public class PlayerReader
{
	// After the plugin's listeners that learn or forget in this tick, so the state holds what they did.
	private static final float AFTER_WHAT_IS_LEARNED_THIS_TICK = -2;
	private static final int INVENTORY_SLOTS = 28;
	private static final long MILLIS_PER_MINUTE = 60_000;
	private static final int[] POUCH_SLOT_KINDS = {VarbitID.RUNE_POUCH_TYPE_1, VarbitID.RUNE_POUCH_TYPE_2,
		VarbitID.RUNE_POUCH_TYPE_3, VarbitID.RUNE_POUCH_TYPE_4, VarbitID.RUNE_POUCH_TYPE_5, VarbitID.RUNE_POUCH_TYPE_6};
	private static final int[] POUCH_SLOT_AMOUNTS = {VarbitID.RUNE_POUCH_QUANTITY_1, VarbitID.RUNE_POUCH_QUANTITY_2,
		VarbitID.RUNE_POUCH_QUANTITY_3, VarbitID.RUNE_POUCH_QUANTITY_4, VarbitID.RUNE_POUCH_QUANTITY_5,
		VarbitID.RUNE_POUCH_QUANTITY_6};
	private static final String FOLLOWER_OUT = "follower out";
	private static final String QUEST_CAPE_EARNED = "quest cape earned";
	private static final String MUSIC_CAPE_EARNED = "music cape earned";
	/** Seen while the bank's own screen is open: not while its PIN is asked, nor the group storage's screen or a deposit box. */
	public static final String BANK_OPEN = "bank open";
	private static final Map<Integer, String> SEEN_WHILE_OPEN = Map.of(
		InterfaceID.BANKMAIN, BANK_OPEN,
		InterfaceID.BANKPIN_KEYPAD, "bank pin asked");
	/** Where every route through the player's own house starts or lands: inside it, the player stands here. */
	private static final WorldPoint HOUSE = new WorldPoint(1858, 7051, 0);
	// The house's rooms are copied from templates that lie here on the map, on every floor.
	private static final WorldArea HOUSE_ROOMS = new WorldArea(1856, 7040, 192, 72, 0);

	@Inject
	Client client;

	@Inject
	EventBus eventBus;

	@Inject
	Remembered remembered;

	@Inject
	FactWatcher factWatcher;

	@Inject
	StepWatcher stepWatcher;

	PlayerState state;
	int ticksSinceLogin;
	boolean questsMayHaveChanged;
	Set<Integer> startedQuests = Set.of();
	Set<Integer> finishedQuests = Set.of();
	Set<String> openInterfaces = new HashSet<>();
	WorldPoint tileLastOutside;
	/** Rooms of instances that every player gets the same copy of, so the tile a room was copied from tells where the player is. */
	List<Area> roomsTheSameForAll = List.of();

	@Inject
	void init(BakedFile bakedFile)
	{
		roomsTheSameForAll = bakedFile.load("instance-rooms", Area.class);
	}

	public void start()
	{
		forgetTheLogin();
		remembered.load();
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
		state = null;
	}

	/** Empty from a login or a hop until its first tick: until then the client's vars read 0, which is not the truth. */
	public Optional<PlayerState> state()
	{
		return Optional.ofNullable(state);
	}

	@Subscribe(priority = AFTER_WHAT_IS_LEARNED_THIS_TICK)
	public void onGameTick(GameTick event)
	{
		ticksSinceLogin++;
		if (questsMayHaveChanged)
		{
			readQuests();
			questsMayHaveChanged = false;
		}
		state = read();
	}

	/** Before the account's first tick, so nothing learned in that tick is saved over what was remembered. */
	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged event)
	{
		remembered.load();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		GameState gameState = event.getGameState();
		if (gameState == GameState.LOGGING_IN || gameState == GameState.HOPPING || gameState == GameState.LOGIN_SCREEN)
		{
			forgetTheLogin();
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		String seen = SEEN_WHILE_OPEN.get(event.getGroupId());
		if (seen != null)
		{
			openInterfaces.add(seen);
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed event)
	{
		openInterfaces.remove(SEEN_WHILE_OPEN.get(event.getGroupId()));
	}

	// Only the game's sending of a storage is read: a tick never reads a container of a thousand items, and the null
	// container after a login sends nothing, so it never empties what is remembered.
	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		Remembered.Storage.of(event.getContainerId())
			.ifPresent(storage -> remembered.see(storage, amountsOf(event.getItemContainer().getItems())));
	}

	// A quest's state is worked out from vars by a client script, 213 scripts in all: too many to run every tick.
	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		questsMayHaveChanged = true;
	}

	private void forgetTheLogin()
	{
		state = null;
		ticksSinceLogin = 0;
		questsMayHaveChanged = true;
		openInterfaces.clear();
	}

	private PlayerState read()
	{
		Player player = client.getLocalPlayer();
		Item[] carried = itemsIn(InventoryID.INV);
		Item[] worn = itemsIn(InventoryID.WORN);
		int[] varps = client.getVarps().clone();
		Map<Integer, Integer> pouchRunes = runesInThePouch(varps);
		WorldPoint tile = tileOf(player);
		boolean inAnInstance = client.getTopLevelWorldView().isInstance();
		if (!inAnInstance)
		{
			tileLastOutside = tile;
		}
		Optional<WorldPoint> inAHouse = inAnInstance ? startInAHouse(tile) : Optional.empty();
		return PlayerState.builder()
			.tile(inAHouse.orElse(tile))
			.inInstance(inAnInstance && inAHouse.isEmpty() && roomsTheSameForAll.stream().noneMatch(room -> room.contains(tile)))
			.aboardBoat(!player.getWorldView().isTopLevel())
			.carried(withRunesOfACarriedPouch(amountsOf(carried), pouchRunes))
			.worn(amountsOf(worn))
			.wornBySlot(bySlot(worn))
			.freeInventorySlots(INVENTORY_SLOTS - (int) stacksIn(carried))
			.realLevels(client.getRealSkillLevels().clone())
			.boostedLevels(client.getBoostedSkillLevels().clone())
			.totalLevel(client.getTotalLevel())
			.combatLevel(player.getCombatLevel())
			.varps(varps)
			.varbits(varbit -> client.getVarbitValue(varps, varbit))
			.startedQuests(startedQuests)
			.finishedQuests(finishedQuests)
			.membersWorld(client.getWorldType().contains(WorldType.MEMBERS))
			.minuteNow(System.currentTimeMillis() / MILLIS_PER_MINUTE)
			.seenNow(seenNow())
			.remembered(remembered.values())
			.stored(remembered.seen())
			.pouchRunes(pouchRunes)
			.ticksSinceLogin(ticksSinceLogin)
			.build();
	}

	private WorldPoint tileOf(Player player)
	{
		WorldView mainMap = client.getTopLevelWorldView();
		WorldView around = player.getWorldView();
		if (around.isTopLevel() && !mainMap.isInstance())
		{
			return player.getWorldLocation();
		}
		LocalPoint place = player.getLocalLocation();
		if (!around.isTopLevel())
		{
			// Aboard a boat the player's own coordinates are the boat's deck, which stays still while it sails.
			place = mainMap.worldEntities().byIndex(around.getId()).transformToMainWorld(place);
		}
		return WorldPoint.fromLocalInstance(client, place);
	}

	/**
	 * Where a route starts in an instance that is a house: in the own house its one tile, in another's the tile outside
	 * its portal, where its exit puts the player. Empty in any other instance.
	 */
	private Optional<WorldPoint> startInAHouse(WorldPoint copiedFrom)
	{
		if (!HOUSE_ROOMS.contains2D(copiedFrom))
		{
			return Optional.empty();
		}
		return factWatcher.isOwnHouseEnteredLast() ? Optional.of(HOUSE) : Optional.ofNullable(tileLastOutside);
	}

	private Item[] itemsIn(int container)
	{
		ItemContainer items = client.getItemContainer(container);
		return items == null ? new Item[0] : items.getItems();
	}

	/** A placeholder in the bank is an item with an amount of nought. */
	private Map<Integer, Integer> amountsOf(Item[] items)
	{
		return Stream.of(items)
			.filter(item -> item.getId() > 0 && item.getQuantity() > 0)
			.collect(Collectors.toUnmodifiableMap(Item::getId, Item::getQuantity, Integer::sum));
	}

	// The pouch's vars keep its runes while it is banked: they count as carried only with the pouch in the inventory.
	private Map<Integer, Integer> withRunesOfACarriedPouch(Map<Integer, Integer> carried, Map<Integer, Integer> pouchRunes)
	{
		if (Collections.disjoint(carried.keySet(), PlayerState.RUNE_POUCHES))
		{
			return carried;
		}
		Map<Integer, Integer> withRunes = new HashMap<>(carried);
		pouchRunes.forEach((rune, amount) -> withRunes.merge(rune, amount, Integer::sum));
		return Collections.unmodifiableMap(withRunes);
	}

	private Map<Integer, Integer> runesInThePouch(int[] varps)
	{
		EnumComposition itemOfARuneKind = client.getEnum(EnumID.RUNEPOUCH_RUNE);
		Map<Integer, Integer> runes = new HashMap<>();
		for (int slot = 0; slot < POUCH_SLOT_KINDS.length; slot++)
		{
			int amount = client.getVarbitValue(varps, POUCH_SLOT_AMOUNTS[slot]);
			if (amount > 0)
			{
				int rune = itemOfARuneKind.getIntValue(client.getVarbitValue(varps, POUCH_SLOT_KINDS[slot]));
				runes.merge(rune, amount, Integer::sum);
			}
		}
		return Collections.unmodifiableMap(runes);
	}

	private long stacksIn(Item[] items)
	{
		return Stream.of(items).filter(item -> item.getId() > 0).count();
	}

	private Map<EquipmentInventorySlot, Integer> bySlot(Item[] worn)
	{
		return Stream.of(EquipmentInventorySlot.values())
			.filter(slot -> slot.getSlotIdx() < worn.length && worn[slot.getSlotIdx()].getId() > 0)
			.collect(Collectors.toUnmodifiableMap(slot -> slot, slot -> worn[slot.getSlotIdx()].getId()));
	}

	private void readQuests()
	{
		Set<Integer> started = new HashSet<>();
		Set<Integer> finished = new HashSet<>();
		for (Quest quest : Quest.values())
		{
			QuestState questState = quest.getState(client);
			if (questState != QuestState.NOT_STARTED)
			{
				(questState == QuestState.FINISHED ? finished : started).add(quest.getId());
			}
		}
		startedQuests = Collections.unmodifiableSet(started);
		finishedQuests = Collections.unmodifiableSet(finished);
	}

	private Set<String> seenNow()
	{
		Set<String> seen = new HashSet<>(openInterfaces);
		seen.addAll(stepWatcher.seenNow());
		if (client.getFollower() != null)
		{
			seen.add(FOLLOWER_OUT);
		}
		int questPointsThereAre = client.getVarbitValue(VarbitID.QP_MAX);
		if (questPointsThereAre > 0 && client.getVarpValue(VarPlayerID.QP) == questPointsThereAre)
		{
			seen.add(QUEST_CAPE_EARNED);
		}
		if (client.getVarbitValue(VarbitID.MUSIC_CAPE_STATUS) > 0)
		{
			seen.add(MUSIC_CAPE_EARNED);
		}
		return Collections.unmodifiableSet(seen);
	}
}
