package com.cluehelper.link;

import com.cluehelper.*;
import com.cluehelper.memory.*;
import com.cluehelper.route.*;
import com.cluehelper.step.*;
import java.util.*;
import java.util.stream.Stream;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.coords.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;
import static java.util.Comparator.comparingInt;
import static java.util.stream.Collectors.toList;

/**
 * Client thread. Juggling master three-steps: the quickest one put down is kept aside, and the torn pieces of its parts
 * are combined onto slower three-steps. The game tells nothing of a master clue until it is read, so the kept clue's
 * parts come from one read and its place is followed through every drop, pick-up and bank visit after it. While the kept
 * clue is quicker than the three-step held, the step guided is the swap, not core's.
 */
@Singleton
public class ThreeStepSwap
{
	static final String KEY = "threeStepSwap";
	/**
	 * The game's time left on a ground item moves by a few ticks on each scene load or relog, so a clue picked up is
	 * matched to the remembered one on its tile with the nearest time left, within this much.
	 */
	private static final int DESPAWN_DRIFT_TICKS = 100;
	private static final int REMIND_TICKS = 500;
	private static final int TICKS_PER_MINUTE = 100;
	/** A drop's ground item can show a tick after the clue leaves the inventory. */
	private static final int DROP_TICKS = 2;
	private static final int NODE_SEARCH_TILES = 15;
	private static final int CLUE = ItemID.TRAIL_CLUE_MASTER;
	/** By part, in core's order. */
	private static final List<Integer> PIECES = List.of(ItemID.TRAIL_MASTER_PART1, ItemID.TRAIL_MASTER_PART2,
		ItemID.TRAIL_MASTER_PART3);
	private static final String MASTER = "master";
	private static final String COMBINE_OPTION = "Combine";
	private static final SubStep DROP = act("Drop the master clue").actItems(Set.of(CLUE)).actOption("Drop").build();
	private static final SubStep PICK_UP = act("Pick up the master clue").groundItem(CLUE).build();
	/** Beside a dropped clue, in the order tried. */
	private static final List<int[]> BESIDE = List.of(new int[]{1, 0}, new int[]{-1, 0}, new int[]{0, 1}, new int[]{0, -1});
	private static final SubStep WITHDRAW = act("Withdraw the master clue").bankItems(Set.of(CLUE)).build();
	private static final SubStep COMBINE = act("Combine the torn clue scrolls").actItems(Set.copyOf(PIECES))
		.actOption(COMBINE_OPTION).build();
	private static final SubStep KEEP = act("Keep this clue: save its torn pieces for your next master clue").build();
	private static final SubStep WITHDRAW_PIECES = act("Withdraw the torn clue scrolls").bankItems(Set.copyOf(PIECES)).build();

	@Inject
	Client client;
	@Inject
	ClueHelperConfig config;
	@Inject
	BankMemory bankMemory;
	@Inject
	StepResolver resolver;
	@Inject
	ThreeStepScorer scorer;
	@Inject
	BundledData bundledData;
	MemorySlot<Clues> remembered;
	/** Whether a master clue was in the inventory at the last tick, and how many pieces. */
	boolean held;
	int pieces;
	/** Whether the bank was open at the last tick. */
	boolean bankWasOpen;
	/** The parts of the three-step held, as core read them, when it is neither tracked clue; null for none. */
	List<String> readParts;
	List<String> comparedParts;
	ThreeStepKeep comparedBy;
	/** Whether {@link #readParts} are quicker than the kept clue's. */
	Speed readSpeed = Speed.UNCOMPARED;
	/** This tick's master clues laid on the ground, by where they lie. */
	final Map<TileItem, WorldPoint> spawned = new LinkedHashMap<>();
	/** This tick's master clue gone from the ground, where it lay, and its time left; null for none. */
	WorldPoint despawnedTile;
	int despawnedTicksLeft;
	Clue dropping;
	int droppedTick;
	/** Where the player stood once all three pieces were held: the read clue is dropped there. */
	WorldPoint piecesTile;

	@Inject
	void init(MemoryStore memory)
	{
		remembered = memory.slot(KEY, Clues.class, Clues::new);
	}

	public void onItemSpawned(ItemSpawned event)
	{
		if (event.getItem().getId() == CLUE)
		{
			spawned.put(event.getItem(), event.getTile().getWorldLocation());
		}
	}

	public void onItemDespawned(ItemDespawned event)
	{
		if (event.getItem().getId() == CLUE)
		{
			despawnedTile = event.getTile().getWorldLocation();
			despawnedTicksLeft = ticksLeft(event.getItem());
		}
	}

	/** Logging out pauses the floor's timer. */
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() != GameState.LOGGED_IN && event.getGameState() != GameState.LOADING)
		{
			held = false;
			pieces = 0;
			remembered.saveHeld();
		}
	}

	/** Call from a GameTick handler after core's, with core's clue and its step. */
	public void onGameTick(ClueScroll coreClue, Step coreStep)
	{
		ItemContainer inventory = client.getItemContainer(InventoryID.INV);
		if (inventory == null)
		{
			return;
		}
		Clues clues = remembered.get();
		boolean heldNow = inventory.contains(CLUE);
		int piecesNow = piecesHeld().size();
		boolean piecesUsed = held && pieces > 0 && piecesNow == 0 && !isAtBank();
		if (piecesUsed)
		{
			combined(clues);
		}
		else if (heldNow && !held)
		{
			taken(clues);
		}
		else if (!heldNow && held)
		{
			putDown(clues, piecesNow == PIECES.size());
		}
		confirmDrop(clues);
		read(clues, coreClue, coreStep);
		countDown(clues);
		compare(clues);
		held = heldNow;
		bankWasOpen = bankMemory.isBankOpen();
		pieces = piecesNow;
		if (piecesNow < PIECES.size())
		{
			piecesTile = null;
		}
		else if (piecesTile == null)
		{
			piecesTile = playerTile();
		}
		spawned.clear();
		despawnedTile = null;
	}

	/** The step to guide: the swap's while one is under way, else core's. */
	public Step guided(Step coreStep)
	{
		Clues clues = remembered.get();
		if (isEveryPartSolved(coreStep))
		{
			boolean keptHeld = config.threeStepSwaps() && clues.kept != null && clues.kept.place == Place.HELD;
			return keptHeld ? keep(coreStep) : combinePieces(coreStep);
		}
		Clue kept = clues.kept;
		if (!config.threeStepSwaps() || kept == null || kept.place == null)
		{
			return coreStep;
		}
		Step swap = swapStep(kept, clues.onto != null && clues.onto.place != null ? clues.onto : null, heldClue(clues),
			piecesHeld(), coreStep);
		return swap != null ? swap : coreStep;
	}

	/** The box's line above the rest when the three-step just read is quicker than the kept one; null otherwise. */
	public String headline()
	{
		Clue kept = remembered.get().kept;
		boolean readQuickerThanKept = config.threeStepSwaps() && readSpeed == Speed.QUICKER && kept != null
			&& kept.place != Place.HELD;
		return readQuickerThanKept ? "Quicker than your kept three-step" : null;
	}

	/** The box's warnings about the kept clue. */
	public List<String> notes()
	{
		Clue kept = remembered.get().kept;
		if (!config.threeStepSwaps() || kept == null)
		{
			return List.of();
		}
		if (kept.place != Place.FLOOR || kept.ticksLeft > REMIND_TICKS)
		{
			return List.of();
		}
		int minutes = (kept.ticksLeft + TICKS_PER_MINUTE - 1) / TICKS_PER_MINUTE;
		return List.of("Your kept clue vanishes in " + minutes + " min: pick it up and drop it again");
	}

	/**
	 * Pieces meant for a slower three-step must not go onto the kept clue by a left click, so the client sorts their
	 * Combine below the other options, after Menu Entry Swapper too; Combine stays in the menu.
	 */
	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		MenuEntry entry = event.getMenuEntry();
		if (COMBINE_OPTION.equals(entry.getOption()) && PIECES.contains(entry.getItemId()) && holdsQuickest())
		{
			entry.setDeprioritized(true);
		}
	}

	private boolean holdsQuickest()
	{
		Clue kept = remembered.get().kept;
		return config.threeStepSwaps() && (kept != null && kept.place == Place.HELD || readSpeed == Speed.QUICKER);
	}

	/**
	 * Each phase of a swap is a step of its own, so the guide moves on as the clues move: to the kept clue with the slow
	 * one, through the kept clue's parts, back to the slow one with the pieces, and onto it.
	 */
	private Step swapStep(Clue kept, Clue onto, Clue tracked, Set<Integer> done, Step coreStep)
	{
		boolean allPieces = done.size() == PIECES.size();
		if (tracked == kept)
		{
			if (onto == null)
			{
				return null;
			}
			return allPieces ? dropAt(onto) : keptParts(kept, done, coreStep);
		}
		if (tracked != null && tracked == onto)
		{
			if (!allPieces)
			{
				return dropAt(kept);
			}
			WorldPoint combineAt = tracked.tile != null ? tracked.tile : playerTile();
			return step(List.of(combineAt), COMBINE);
		}
		if (readSpeed == Speed.SLOWER)
		{
			return allPieces ? null : dropAt(kept);
		}
		if (readSpeed == Speed.QUICKER)
		{
			if (!allPieces || piecesTile == null)
			{
				return null;
			}
			return step(List.of(piecesTile), DROP.toBuilder().waypoint(piecesTile).build());
		}
		if (!held && onto != null)
		{
			return allPieces ? takeAt(onto) : takeAt(kept);
		}
		return null;
	}

	/** Null for a clue held. A clue is dropped beside one on the floor, so each lies apart and is picked up on its own. */
	private Step dropAt(Clue clue)
	{
		if (clue.place == Place.FLOOR)
		{
			WorldPoint tile = clue.beside != null ? clue.beside : clue.tile;
			return onFloor(tile, DROP.toBuilder());
		}
		return inBank(clue, DROP);
	}

	/** Null for a clue held: picked up where it lies, or withdrawn. */
	private Step takeAt(Clue clue)
	{
		if (clue.place == Place.FLOOR)
		{
			return onFloor(clue.tile, PICK_UP.toBuilder().groundItemTile(clue.tile));
		}
		return inBank(clue, WITHDRAW);
	}

	private Step onFloor(WorldPoint tile, SubStep.SubStepBuilder act)
	{
		WalkData walk = bundledData.getWalk().getNow(null);
		return step(List.of(walk == null ? tile : walkNodeNear(walk.getTable(), tile)), act.waypoint(tile).build());
	}

	/** Null unless the clue is in the bank and the walk data has loaded. */
	private Step inBank(Clue clue, SubStep act)
	{
		WalkData walk = bundledData.getWalk().getNow(null);
		return clue.place == Place.BANK && walk != null ? step(walk.getTable().bankTiles(), act) : null;
	}

	/**
	 * The route ends at a walk node, the only tiles it reaches from afar: the one nearest where the clue lies, from which
	 * the act's own tile is walked to. The tile itself when none is near.
	 */
	private static WorldPoint walkNodeNear(WalkTable table, WorldPoint tile)
	{
		for (int ring = 0; ring <= NODE_SEARCH_TILES; ring++)
		{
			for (int dx = -ring; dx <= ring; dx++)
			{
				for (int dy = -ring; dy <= ring; dy++)
				{
					WorldPoint near = tile.dx(dx).dy(dy);
					if (Math.max(Math.abs(dx), Math.abs(dy)) == ring && table.node(near) != WalkTable.NO_NODE)
					{
						return near;
					}
				}
			}
		}
		return tile;
	}

	private static Step step(List<WorldPoint> targets, SubStep act)
	{
		return Step.builder().key(ClueTypes.THREE_STEP + ":" + act.getText()).type(ClueTypes.THREE_STEP).tier(MASTER)
			.text(act.getText()).kind(TargetKind.ANY_OF).targets(targets).data(StepIndex.Entry.ofActs(List.of(act))).build();
	}

	/**
	 * Core strikes out each part once it is solved: with none left, the torn pieces are combined. A three-step whose
	 * parts the data doesn't hold is not taken for one.
	 */
	private static boolean isEveryPartSolved(Step coreStep)
	{
		return coreStep != null && ClueTypes.THREE_STEP.equals(coreStep.getType()) && coreStep.getData() != StepIndex.Entry.NONE
			&& coreStep.getTargets().isEmpty();
	}

	/** The kept clue is the quickest: its pieces are for the next master clue, never combined onto it. */
	private Step keep(Step coreStep)
	{
		WorldPoint here = playerTile();
		return here == null ? coreStep : step(List.of(here), KEEP);
	}

	/** Where the pieces are combined: here when all three are carried, else from the bank, if they are there. */
	private Step combinePieces(Step coreStep)
	{
		WorldPoint here = playerTile();
		if (piecesHeld().size() == PIECES.size())
		{
			return here == null ? coreStep : step(List.of(here), COMBINE);
		}
		BankMemory.Seen bank = bankMemory.getBank();
		WalkData walk = bundledData.getWalk().getNow(null);
		boolean banked = bank != null && PIECES.stream().anyMatch(bank.items::containsKey);
		return banked && walk != null ? step(walk.getTable().bankTiles(), WITHDRAW_PIECES) : coreStep;
	}

	private static SubStep.SubStepBuilder act(String text)
	{
		return SubStep.of(SubStep.Kind.ACT, text);
	}

	/** From the bank if one of the clues is in it, else by the ground item that went; any other master clue is new. */
	private void taken(Clues clues)
	{
		Clue taken = isAtBank()
			? tracked(clues).filter(clue -> clue.place == Place.BANK).findFirst().orElse(null)
			: pickedUp(tracked(clues), despawnedTile, despawnedTicksLeft);
		readParts = null;
		if (taken != null)
		{
			taken.place = Place.HELD;
			taken.tile = playerTile();
			remembered.set(clues);
		}
	}

	/**
	 * The clue on the floor at the tile a master clue went from. Alone there, it is that clue, however far the remembered
	 * time left drifted (a crash loses up to a minute of counting). Two on one tile are told apart by the time left nearest
	 * the ground item's; null when none lay there.
	 */
	static Clue pickedUp(Stream<Clue> clues, WorldPoint tile, int ticksLeft)
	{
		List<Clue> there = clues.filter(clue -> clue.place == Place.FLOOR && tile != null && tile.equals(clue.tile)).collect(toList());
		if (there.size() == 1)
		{
			return there.get(0);
		}
		return there.stream().filter(clue -> Math.abs(clue.ticksLeft - ticksLeft) <= DESPAWN_DRIFT_TICKS)
			.min(comparingInt(clue -> Math.abs(clue.ticksLeft - ticksLeft))).orElse(null);
	}

	private int ticksLeft(TileItem item)
	{
		return item.getDespawnTime() - client.getTickCount();
	}

	private void putDown(Clues clues, boolean allPieces)
	{
		Clue down = heldClue(clues);
		if (down == null && readParts != null)
		{
			down = learn(clues, allPieces);
		}
		readParts = null;
		readSpeed = Speed.UNCOMPARED;
		if (down == null)
		{
			return;
		}
		if (isAtBank())
		{
			down.place = Place.BANK;
			remembered.set(clues);
			return;
		}
		dropping = down;
		droppedTick = client.getTickCount();
	}

	/**
	 * The read three-step put down without combining: the quickest becomes the kept clue, and the clue kept before is the
	 * one its pieces go onto. A slower one is what the kept clue's pieces go onto.
	 */
	private Clue learn(Clues clues, boolean allPieces)
	{
		Clue learned = new Clue(readParts);
		if (clues.kept == null || readSpeed == Speed.QUICKER)
		{
			clues.onto = allPieces && clues.kept != null ? clues.kept : clues.onto;
			clues.kept = learned;
			return learned;
		}
		if (readSpeed == Speed.SLOWER)
		{
			clues.onto = learned;
			return learned;
		}
		return null;
	}

	/** The pieces went onto the clue held, which moved on to its next step or, finished, became a casket. */
	private void combined(Clues clues)
	{
		Clue held = heldClue(clues);
		readParts = null;
		if (held != null)
		{
			forget(clues, held);
			remembered.set(clues);
		}
	}

	/** A clue that left the inventory without its ground item showing was used up, not dropped. */
	private void confirmDrop(Clues clues)
	{
		if (dropping == null)
		{
			return;
		}
		WorldPoint at = playerTile();
		TileItem item = spawned.keySet().stream().filter(spawn -> at != null && spawned.get(spawn).distanceTo(at) <= 1)
			.findFirst().orElse(null);
		if (item != null)
		{
			dropping.place = Place.FLOOR;
			dropping.tile = spawned.remove(item);
			dropping.beside = besideTile(dropping.tile, clues);
			dropping.ticksLeft = ticksLeft(item);
		}
		else if (client.getTickCount() - droppedTick < DROP_TICKS)
		{
			return;
		}
		else
		{
			forget(clues, dropping);
		}
		dropping = null;
		remembered.set(clues);
	}

	/** A free tile next to a dropped clue, reachable from it, with no other clue on it; the clue's own if there is none. */
	private WorldPoint besideTile(WorldPoint tile, Clues clues)
	{
		WorldArea from = new WorldArea(tile, 1, 1);
		for (int[] step : BESIDE)
		{
			WorldPoint next = tile.dx(step[0]).dy(step[1]);
			if (from.canTravelInDirection(client.getTopLevelWorldView(), step[0], step[1]) && tracked(clues).noneMatch(clue -> next.equals(clue.tile)))
			{
				return next;
			}
		}
		return tile;
	}

	/**
	 * A read tells which clue is held: a tracked one by its parts, or another three-step. A clue thought held that reads
	 * as something else was never there: its place is no longer known.
	 */
	private void read(Clues clues, ClueScroll coreClue, Step coreStep)
	{
		if (coreStep == null || !MASTER.equals(coreStep.getTier()))
		{
			return;
		}
		List<String> parts = CoreClueReader.threeStepParts(coreClue);
		if (clues.kept == null && !parts.isEmpty() && config.threeStepSwaps())
		{
			clues.kept = new Clue(parts);
		}
		Clue known = tracked(clues).filter(clue -> clue.parts.equals(parts) && !isPutDown(clue)).findFirst().orElse(null);
		boolean twinPutDown = tracked(clues).anyMatch(clue -> clue.parts.equals(parts) && isPutDown(clue));
		Clue thought = heldClue(clues);
		List<String> other = known == null && !twinPutDown && !parts.isEmpty() ? parts : null;
		if (thought == known && Objects.equals(other, readParts))
		{
			return;
		}
		if (thought != null && thought != known)
		{
			thought.place = null;
		}
		if (known != null)
		{
			known.place = Place.HELD;
		}
		readParts = other;
		remembered.set(clues);
	}

	/** Only logged-in ticks count, as for the game's own timer; written to the profile once a minute. */
	private void countDown(Clues clues)
	{
		List<Clue> floor = tracked(clues).filter(clue -> clue.place == Place.FLOOR).collect(toList());
		if (floor.isEmpty())
		{
			return;
		}
		floor.forEach(clue -> clue.ticksLeft--);
		floor.stream().filter(clue -> clue.ticksLeft <= 0).forEach(clue -> forget(clues, clue));
		if (client.getTickCount() % TICKS_PER_MINUTE == 0)
		{
			remembered.set(clues);
		}
		else
		{
			remembered.hold(clues);
		}
	}

	/** The read three-step against the kept clue, scored again for each new read and each change of the setting. */
	private void compare(Clues clues)
	{
		ThreeStepKeep by = config.threeStepKeep();
		if (readParts == null || clues.kept == null || !config.threeStepSwaps())
		{
			comparedParts = null;
			return;
		}
		if (readParts.equals(comparedParts) && by == comparedBy)
		{
			return;
		}
		List<String> parts = readParts;
		readSpeed = Speed.UNCOMPARED;
		if (scorer.compare(parts, clues.kept.parts, quicker -> readSpeed = parts.equals(readParts) ? Speed.of(quicker) : readSpeed))
		{
			comparedParts = parts;
			comparedBy = by;
		}
	}

	/**
	 * A clue read with the same parts as one lying on the floor or in the bank is its twin, as quick: it is done as it is,
	 * never swapped, and the clue put down stays where it lies.
	 */
	private static boolean isPutDown(Clue clue)
	{
		return clue.place == Place.FLOOR || clue.place == Place.BANK;
	}

	/**
	 * The bank is open, or closed this tick: an item withdrawn or deposited as it closes moves on the tick the close is
	 * already seen.
	 */
	private boolean isAtBank()
	{
		return bankMemory.isBankOpen() || bankWasOpen;
	}

	private static Clue heldClue(Clues clues)
	{
		return tracked(clues).filter(clue -> clue.place == Place.HELD).findFirst().orElse(null);
	}

	private static Stream<Clue> tracked(Clues clues)
	{
		return Stream.of(clues.kept, clues.onto).filter(Objects::nonNull);
	}

	private static void forget(Clues clues, Clue clue)
	{
		clues.kept = clues.kept == clue ? null : clues.kept;
		clues.onto = clues.onto == clue ? null : clues.onto;
	}

	/** By part index. */
	private Set<Integer> piecesHeld()
	{
		ItemContainer inventory = client.getItemContainer(InventoryID.INV);
		Set<Integer> held = new HashSet<>();
		for (int part = 0; part < PIECES.size(); part++)
		{
			if (inventory != null && inventory.contains(PIECES.get(part)))
			{
				held.add(part);
			}
		}
		return held;
	}

	/**
	 * The kept clue's parts: core's once the held clue is read again, which names and marks their NPCs, else the step
	 * data's by the parts' texts.
	 */
	private Step keptParts(Clue kept, Set<Integer> done, Step coreStep)
	{
		boolean read = coreStep != null && ClueTypes.THREE_STEP.equals(coreStep.getType());
		return read ? coreStep : resolver.threeStep(kept.parts, done, this::npcName);
	}

	/** The NPC's name as it shows: a multi-NPC (the Warriors' Guild doorman) is named only in its shown form; else null. */
	private String npcName(int npcId)
	{
		NPCComposition npc = client.getNpcDefinition(npcId);
		NPCComposition shown = npc.getConfigs() == null ? npc : npc.transform();
		String name = shown == null ? null : shown.getName();
		return name == null || "null".equals(name) ? null : name;
	}

	private WorldPoint playerTile()
	{
		Player local = client.getLocalPlayer();
		return local == null ? null : local.getWorldLocation();
	}

	private enum Speed
	{
		UNCOMPARED, QUICKER, SLOWER;

		static Speed of(boolean quicker)
		{
			return quicker ? QUICKER : SLOWER;
		}
	}

	enum Place
	{
		HELD,
		BANK,
		FLOOR
	}

	/** Kept in the profile. */
	static final class Clues
	{
		Clue kept;
		/** While a swap is under way: the three-step the pieces go onto. */
		Clue onto;
	}

	static final class Clue
	{
		List<String> parts = List.of();
		/** Null once the plugin lost track of it. */
		Place place;
		/** On the floor, where it lies; held, where it was taken. */
		WorldPoint tile;
		/** On the floor: the free tile next to it, where another clue is dropped. */
		WorldPoint beside;
		/** On the floor: the logged-in ticks until it vanishes. */
		int ticksLeft;

		Clue()
		{
		}

		Clue(List<String> parts)
		{
			this.parts = List.copyOf(parts);
		}
	}
}
