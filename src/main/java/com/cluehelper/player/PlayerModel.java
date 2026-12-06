package com.cluehelper.player;

import com.cluehelper.*;
import com.cluehelper.memory.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import javax.inject.*;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;

/**
 * Event handlers run on the client thread and only mark the model dirty; {@link #onGameTick()} rebuilds the snapshot
 * at most once per tick. Off the client thread, read snapshots only.
 */
@Singleton
public class PlayerModel
{
	private static final PlayerSnapshot EMPTY = PlayerSnapshot.builder().build();
	/**
	 * Health and prayer points below the level come back on their own, and no requirement reads them: only a boost goes
	 * into the snapshot, so a hit or a prayer drain plans nothing again.
	 */
	private static final Set<Skill> SPENT_LEVELS = EnumSet.of(Skill.HITPOINTS, Skill.PRAYER);
	private static final Set<Integer> RUNE_POUCHES = Tables.idSet("rune pouches");
	private static final int[] POUCH_TYPES = Tables.rows("rune pouch slots").stream().mapToInt(row -> row.id(0)).toArray();
	private static final int[] POUCH_QUANTITIES = Tables.rows("rune pouch slots").stream().mapToInt(row -> row.id(1)).toArray();
	private static final List<Integer> OWN_VARPS = List.of(VarPlayerID.QP, VarPlayerID.AIDE_TELE_TIMER,
		VarPlayerID.SLUG2_REGIONUID);
	/** Last Man Standing worlds aren't here: outside the arena they play as ordinary worlds. */
	private static final Set<WorldType> DORMANT_WORLDS = EnumSet.of(WorldType.SEASONAL, WorldType.DEADMAN,
		WorldType.BETA_WORLD, WorldType.TOURNAMENT_WORLD, WorldType.QUEST_SPEEDRUNNING, WorldType.PVP_ARENA,
		WorldType.NOSAVE_MODE);

	public static final int UNKNOWN_TICK = -1;
	private static final int INVENTORY_SLOTS = 28;
	private static final int KEPT_UNSKULLED = 3;

	@Inject
	Client client;
	@Inject
	BankMemory bankMemory;
	@Inject
	MemoryStore memory;
	@Inject
	UnlockMemory unlockMemory;
	@Inject
	KeyRingMemory keyRing;
	@Inject
	GrownPatches grownPatches;
	@Inject
	ChargeReader chargeReader;
	@Inject
	CheckLines checkLines;
	@Inject
	MusicTracks musicTracks;
	@Inject
	BundledData bundledData;
	final List<Consumer<PlayerSnapshot>> listeners = new CopyOnWriteArrayList<>();
	final Queue<Integer> pendingVarbits = new ConcurrentLinkedQueue<>();
	final Queue<Integer> pendingVarps = new ConcurrentLinkedQueue<>();

	final Set<Integer> watchedVarbits = new HashSet<>();
	final Set<Integer> watchedVarps = new HashSet<>();
	final Set<Integer> watchedVarpIndices = new HashSet<>();
	Map<Quest, QuestState> quests = Map.of();
	boolean questsRead;
	volatile boolean questsDirty;
	Set<String> lockedTrackNames = Set.of();
	int missingQuestPoints;
	volatile boolean musicDirty;
	volatile boolean dirty;
	/** Between logging in or hopping and the scene: every scene load ends in LOGGED_IN, a teleport's too. */
	boolean loginPending;
	HouseState house = HouseState.NONE;
	long memoryVersion = -1;
	long version;

	/** Null until the rune data has loaded, and for good when it is unreadable. */
	@Getter
	volatile RuneModel runeModel;
	/** Null while logged out. */
	@Getter
	volatile PlayerSnapshot snapshot;
	/**
	 * Read every tick. A snapshot copies it only when its kind or Wilderness level changes, so walking doesn't make a
	 * new snapshot version.
	 */
	@Getter
	volatile Position position = Position.NONE;
	/**
	 * The tick a pending Spellbook Swap began; {@link #UNKNOWN_TICK} when none is pending, or it was already pending
	 * when first seen.
	 */
	@Getter
	volatile int pendingRevertSinceTick = UNKNOWN_TICK;

	public void start()
	{
		List<Integer> varbits = new ArrayList<>(Tables.idSet("player varbits"));
		for (int i = 0; i < POUCH_TYPES.length; i++)
		{
			varbits.add(POUCH_TYPES[i]);
			varbits.add(POUCH_QUANTITIES[i]);
		}
		varbits.addAll(ChargeReader.chargeVarbits());
		varbits.addAll(GrownPatches.allotmentVarbits());
		watch(varbits, OWN_VARPS);
		bundledData.getRunes().thenAccept(runes -> runeModel = runes);
		dirty = true;
		questsDirty = true;
		musicDirty = true;
	}

	public void stop()
	{
		snapshot = null;
		position = Position.NONE;
	}

	/** On a Leagues, Deadman, speedrun, beta or tournament world, where the plugin guides nothing. */
	public boolean isDormant()
	{
		PlayerSnapshot current = snapshot;
		return current != null && current.getDormantReason() != null;
	}

	public Runnable addListener(Consumer<PlayerSnapshot> listener)
	{
		listeners.add(listener);
		return () -> listeners.remove(listener);
	}

	/** Any thread; the vars are watched from the next tick on. */
	public void watch(Collection<Integer> varbits, Collection<Integer> varps)
	{
		pendingVarbits.addAll(varbits);
		pendingVarps.addAll(varps);
	}

	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGGING_IN || event.getGameState() == GameState.HOPPING)
		{
			loginPending = true;
		}
		else if (event.getGameState() == GameState.LOGGED_IN)
		{
			questsDirty |= loginPending;
			musicDirty |= loginPending;
			loginPending = false;
			dirty = true;
		}
		else if (event.getGameState() == GameState.LOGIN_SCREEN)
		{
			snapshot = null;
			position = Position.NONE;
			questsRead = false;
			quests = Map.of();
		}
	}

	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (event.getContainerId() == InventoryID.INV || event.getContainerId() == InventoryID.WORN
			|| event.getContainerId() == InventoryID.HUNTSMANS_KIT)
		{
			dirty = true;
		}
	}

	public void onVarbitChanged(VarbitChanged event)
	{
		if (event.getVarpId() == VarPlayerID.QP || event.getVarpId() == VarPlayerID.QP_TOTAL)
		{
			questsDirty = true;
		}
		if (event.getVarpId() == VarPlayerID.FAIRYRING_HISTORY || watchedVarpIndices.contains(event.getVarpId()))
		{
			dirty = true;
		}
	}

	/** Called from any thread. The table is too long to read on every varp change, so it is read at login and here. */
	public void onMusicTrackUnlocked()
	{
		musicDirty = true;
	}

	public void onStatChanged()
	{
		dirty = true;
	}

	/** Whether owning {@code itemId} counts for what it would bring: false for an uncounted one. */
	public boolean counts(int itemId)
	{
		return !keyRing.uncounted().contains(itemId);
	}

	/** {@code items} without the uncounted ones. */
	public Map<Integer, Integer> counted(Map<Integer, Integer> items)
	{
		Map<Integer, Integer> counted = new HashMap<>(items);
		counted.keySet().removeAll(keyRing.uncounted());
		return counted;
	}

	/** Client thread. */
	public void setHouse(HouseState next)
	{
		house = next;
		dirty = true;
	}

	/** Time Tracking stored one of the patches {@link GrownPatches} reads. */
	public void onGrownPatchChanged()
	{
		dirty = true;
	}

	public void onChargesLearned()
	{
		dirty = true;
	}

	/** Client thread. Also answers for items that aren't held, such as the remembered bank's. */
	public Map<Integer, Charge> charges(Collection<Integer> itemIds)
	{
		Map<Integer, Charge> charges = new HashMap<>(chargeReader.read(itemIds));
		for (int id : itemIds)
		{
			CheckLines.Checked checked = checkLines.charges().get(id);
			if (checked != null)
			{
				charges.putIfAbsent(id, new Charge(checked.charges));
			}
		}
		return charges;
	}

	public void onGameTick()
	{
		if (client.getGameState() != GameState.LOGGED_IN || client.getLocalPlayer() == null || runeModel == null)
		{
			return;
		}
		resolveWatches();
		Position now = readPosition();
		PlayerSnapshot last = snapshot;
		if (last == null || now.getKind() != last.getPosition().getKind()
			|| wildernessLevel(now) != last.getWildernessLevel())
		{
			dirty = true;
		}
		position = now;
		if (memory.getVersion() != memoryVersion)
		{
			memoryVersion = memory.getVersion();
			dirty = true;
		}
		if (questsDirty)
		{
			questsDirty = false;
			quests = readQuests();
			missingQuestPoints = Math.max(0, client.getVarbitValue(VarbitID.QP_MAX) - client.getVarpValue(VarPlayerID.QP));
			questsRead = true;
			dirty = true;
		}
		if (musicDirty)
		{
			musicDirty = false;
			lockedTrackNames = musicTracks.locked();
			dirty = true;
		}
		if (dirty)
		{
			dirty = false;
			PlayerSnapshot built = build(now);
			if (isUnchanged(last, built))
			{
				return;
			}
			version = built.getVersion();
			trackPendingRevert(last, built);
			snapshot = built;
			listeners.forEach(listener -> listener.accept(built));
		}
	}

	/**
	 * Every memory write marks the model dirty, many about nothing the snapshot holds (a learned left click): the last
	 * snapshot then stays, so nothing plans again. A tile walked since is no change either: only its kind is.
	 */
	private static boolean isUnchanged(PlayerSnapshot last, PlayerSnapshot built)
	{
		return last != null && built.getPosition().getKind() == last.getPosition().getKind()
			&& built.toBuilder().version(last.getVersion()).position(last.getPosition()).build().equals(last);
	}

	private void trackPendingRevert(PlayerSnapshot last, PlayerSnapshot built)
	{
		boolean pending = built.getSpellbook() != null && built.getSpellbook().isPendingRevert();
		boolean wasPending = last != null && last.getSpellbook() != null && last.getSpellbook().isPendingRevert();
		if (!pending)
		{
			pendingRevertSinceTick = UNKNOWN_TICK;
		}
		else if (!wasPending)
		{
			pendingRevertSinceTick = last == null ? UNKNOWN_TICK : client.getTickCount();
		}
	}

	private void resolveWatches()
	{
		Integer id;
		boolean added = false;
		while ((id = pendingVarbits.poll()) != null)
		{
			if (watchedVarbits.add(id))
			{
				VarbitComposition varbit = client.getVarbit(id);
				if (varbit != null)
				{
					watchedVarpIndices.add(varbit.getIndex());
				}
				added = true;
			}
		}
		while ((id = pendingVarps.poll()) != null)
		{
			if (watchedVarps.add(id))
			{
				watchedVarpIndices.add(id);
				added = true;
			}
		}
		if (added)
		{
			dirty = true;
		}
	}

	/**
	 * Client thread. The player's tile in the top-level scene, the space scene objects give theirs in: aboard a boat the
	 * player's own tile is in the boat's coordinates, so the boat's is given. Null before login.
	 */
	public WorldPoint sceneTile()
	{
		Player local = client.getLocalPlayer();
		WorldView view = local == null ? null : local.getWorldView();
		if (view == null || view.getId() == WorldView.TOPLEVEL)
		{
			return local == null ? null : local.getWorldLocation();
		}
		WorldEntity boat = client.getTopLevelWorldView().worldEntities().byIndex(view.getId());
		return boat == null ? null : WorldPoint.fromLocal(client, boat.getLocalLocation());
	}

	private Position readPosition()
	{
		Player player = client.getLocalPlayer();
		WorldView topLevel = client.getTopLevelWorldView();
		WorldView view = player.getWorldView();
		boolean onBoat = view != null && view.getId() != WorldView.TOPLEVEL;
		if (onBoat)
		{
			WorldEntity boat = topLevel.worldEntities().byIndex(view.getId());
			WorldPoint boatTile = boat == null ? null : WorldPoint.fromLocalInstance(client, boat.getLocalLocation());
			return PositionRules.onBoat(boatTile);
		}
		return PositionRules.onFoot(WorldPoint.fromLocalInstance(client, player.getLocalLocation()), topLevel.isInstance());
	}

	private static int wildernessLevel(Position position)
	{
		return position.getKind() == Position.Kind.POH ? 0 : PositionRules.wildernessLevel(position.getTile());
	}

	private Map<Quest, QuestState> readQuests()
	{
		Map<Quest, QuestState> states = new EnumMap<>(Quest.class);
		for (Quest quest : Quest.values())
		{
			states.put(quest, quest.getState(client));
		}
		return states;
	}

	private PlayerSnapshot build(Position now)
	{
		Map<Integer, Integer> inventory = counted(contents(InventoryID.INV));
		Map<Integer, Integer> worn = counted(contents(InventoryID.WORN));
		boolean pouchHeld = inventory.keySet().stream().anyMatch(RUNE_POUCHES::contains);
		Set<Integer> held = new HashSet<>(inventory.keySet());
		held.addAll(worn.keySet());
		Set<WorldType> worldTypes = client.getWorldType();
		return PlayerSnapshot.builder()
			.version(version + 1)
			.position(now)
			.wildernessLevel(wildernessLevel(now))
			.membersWorld(worldTypes.contains(WorldType.MEMBERS))
			.dormantReason(dormantReason(worldTypes))
			.accountType(AccountType.of(client.getVarbitValue(VarbitID.IRONMAN)))
			.inventory(bankMemory.withKit(inventory))
			.worn(worn)
			.pouch(pouchHeld ? pouch() : Map.of())
			.boostedLevels(boostedLevels())
			.realLevels(realLevels())
			.totalLevel(client.getTotalLevel())
			.combatLevel(client.getLocalPlayer().getCombatLevel())
			.lockedMusicTracks(lockedTrackNames.size())
			.lockedTrackNames(lockedTrackNames)
			.missingQuestPoints(missingQuestPoints)
			.questsRead(questsRead)
			.quests(quests)
			.varbits(watched(watchedVarbits, client::getVarbitValue))
			.varps(watched(watchedVarps, client::getVarpValue))
			.spellbook(spellbook())
			.charges(charges(held))
			.freeInventorySlots(Math.max(0, INVENTORY_SLOTS - usedInventorySlots()))
			.weight(client.getWeight())
			.house(house)
			.plantedTrees(grownPatches.grown())
			.growingAllotments(grownPatches.growingAllotments())
			.unlocks(unlockMemory.unlocks())
			.lastFairyRing(lastFairyRing())
			.lastTabletMade(client.getVarpValue(VarPlayerID.TELETAB_LAST_CRAFTED))
			.keptOnDeath(keptOnDeath())
			.build();
	}

	private int keptOnDeath()
	{
		int skull = client.getLocalPlayer().getSkullIcon();
		boolean skulled = skull >= 0 && skull != SkullIcon.SKULL_FIGHT_PIT;
		return skulled ? 0 : KEPT_UNSKULLED;
	}

	private int usedInventorySlots()
	{
		ItemContainer inventory = client.getItemContainer(InventoryID.INV);
		return inventory == null ? 0 : (int) Arrays.stream(inventory.getItems()).filter(PlayerSnapshot::isRealItem).count();
	}

	private static Map<Integer, Integer> watched(Set<Integer> ids, IntUnaryOperator read)
	{
		Map<Integer, Integer> values = new HashMap<>();
		ids.forEach(id -> values.put(id, read.applyAsInt(id)));
		return values;
	}

	private Map<Skill, Integer> boostedLevels()
	{
		Map<Skill, Integer> boosted = new EnumMap<>(Skill.class);
		for (Skill skill : Skill.values())
		{
			int current = client.getBoostedSkillLevel(skill);
			boosted.put(skill, SPENT_LEVELS.contains(skill) ? Math.max(current, client.getRealSkillLevel(skill)) : current);
		}
		return boosted;
	}

	private Map<Skill, Integer> realLevels()
	{
		Map<Skill, Integer> real = new EnumMap<>(Skill.class);
		for (Skill skill : Skill.values())
		{
			real.put(skill, client.getRealSkillLevel(skill));
		}
		return real;
	}

	/** The code the rings' Last-destination goes to, or null before the player's first ring teleport. */
	private String lastFairyRing()
	{
		return client.getVarbitValue(VarbitID.FAIRYRING_LASTLOC_SET) == 0 ? null : FairyCode.of(client.getVarbitValue(VarbitID.FAIRYRING_LASTLOC));
	}

	private Map<Integer, Integer> contents(int containerId)
	{
		Map<Integer, Integer> contents = new HashMap<>();
		ItemContainer container = client.getItemContainer(containerId);
		if (container != null)
		{
			for (Item item : container.getItems())
			{
				if (PlayerSnapshot.isRealItem(item))
				{
					contents.merge(item.getId(), item.getQuantity(), Integer::sum);
				}
			}
		}
		return contents;
	}

	private Map<Integer, Integer> pouch()
	{
		Map<Integer, Integer> runes = new HashMap<>();
		for (int i = 0; i < POUCH_TYPES.length; i++)
		{
			int rune = runeModel.pouchRune(client.getVarbitValue(POUCH_TYPES[i]));
			int quantity = client.getVarbitValue(POUCH_QUANTITIES[i]);
			if (rune > 0 && quantity > 0)
			{
				runes.merge(rune, quantity, Integer::sum);
			}
		}
		return runes;
	}

	private SpellbookState spellbook()
	{
		return new SpellbookState(
			Book.of(client.getVarbitValue(VarbitID.SPELLBOOK)),
			client.getVarbitValue(VarbitID.LUNAR_SPELLBOOK_CHANGE) == 1,
			Math.max(0, SpellbookState.CAPE_CHANGES_PER_DAY - client.getVarbitValue(VarbitID.SB_SWAP_CHECK)),
			client.getVarbitValue(VarbitID.ARCEUUS_SPELLBOOK_UNLOCKED) == 1,
			quests.get(Quest.DESERT_TREASURE_I) == QuestState.FINISHED,
			quests.get(Quest.LUNAR_DIPLOMACY) == QuestState.FINISHED);
	}

	private static String dormantReason(Set<WorldType> worldTypes)
	{
		return worldTypes.stream().filter(DORMANT_WORLDS::contains).findFirst()
			.map(type -> type.name().toLowerCase(Locale.ROOT).replace('_', ' ') + " world").orElse(null);
	}

	/** Client thread. Whether an inventory item's name starts with {@code nameStart}, lower case. */
	public boolean carriesItemNamed(String nameStart)
	{
		return now().carriesItemNamed(nameStart, id -> client.getItemDefinition(id).getName());
	}

	/** Client thread. Held or worn: an item put away (in a deposit box) is gone from both. */
	public boolean holdsOrWearsItemNamed(String nameStart)
	{
		return now().holdsOrWearsItemNamed(nameStart, id -> client.getItemDefinition(id).getName());
	}

	/** How many the inventory and worn hold together; 0 while logged out. */
	public int carried(int itemId)
	{
		return now().carried(itemId);
	}

	/** Inventory and worn; empty while logged out. */
	public Set<Integer> carriedIds()
	{
		return now().carriedIds();
	}

	public Set<Integer> inventoryIds()
	{
		return Collections.unmodifiableSet(now().getInventory().keySet());
	}

	public boolean finished(Quest quest)
	{
		return now().finished(quest);
	}

	public Set<Integer> wornIds()
	{
		return Collections.unmodifiableSet(now().getWorn().keySet());
	}

	/** The standard book until the spellbook is read. */
	public Book currentBook()
	{
		SpellbookState spellbook = now().getSpellbook();
		return spellbook == null ? Book.STANDARD : spellbook.getBook();
	}

	/** The snapshot, or an empty one while logged out. */
	public PlayerSnapshot now()
	{
		PlayerSnapshot snapshot = getSnapshot();
		return snapshot == null ? EMPTY : snapshot;
	}
}
