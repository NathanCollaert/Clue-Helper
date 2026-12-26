package com.cluehelper.player;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Fact;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.*;
import javax.inject.*;
import lombok.Getter;
import net.runelite.api.*;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.coords.*;
import net.runelite.api.events.*;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.*;
import net.runelite.client.util.Text;

/**
 * Learns what the game does not tell: an unlock from a line, a trip that worked or a varbit, a grown tree from a
 * spirit tree's list or its patch, a charge's count from the plugins that count charges, the pieces of the player's
 * own house from its objects. What to watch for is the baked list of facts.
 */
@Singleton
public class FactWatcher
{
	private static final String FACTS_FILE = "facts";
	// A walk or a run moves the player two tiles a tick at most.
	private static final int FURTHEST_STEP = 2;
	// From the click on an item to its landing: a list to pick from and the longest teleport.
	private static final int TICKS_A_TRIP_MAY_TAKE = 30;
	// On the first ticks in a region the patch's varbit can still speak of the region before.
	private static final int TICKS_UNTIL_A_PATCH_IS_TOLD = 3;
	// The list of places takes one of two forms, by the player's setting. Its rows are the children of these.
	private static final int ROWS_OF_THE_OLD_MENU = 3;
	private static final int ROWS_OF_THE_NEW_MENU = 9;
	// Every spirit tree's list has this place, and no other list of the same interface has.
	private static final String IN_EVERY_SPIRIT_TREE_MENU = "Tree Gnome Village";
	private static final String GREYED_OUT = "<col=5f5f5f>";
	private static final Set<Integer> HOUSE_EXITS = Set.of(ObjectID.POH_EXIT_PORTAL, ObjectID.POH_EXIT_PORTAL_WILDERNESS);
	private static final String ENTER_PORTAL = "enter portal";
	// A click's option and target, in lower case. Nothing tells the own house from another's once inside, so only the
	// way in does. "your house" is the spirit tree's place and the portal's "Go to your house".
	private static final List<String> WAYS_INTO_THE_OWN_HOUSE = List.of("cast teleport to house",
		"break teleport to house", "inside teleport to house", "tele to poh", "home portal", "home max cape",
		"build mode portal", ENTER_PORTAL, "your house", "last-destination (diq)", "use code d i q",
		"confirm player-owned house");
	private static final List<String> WAYS_INTO_ANOTHERS_HOUSE = List.of("friend's house", "house advertisement");
	// From the click on a way in until the last look around: the way in takes some ticks, and the house's objects come
	// in over the first ticks inside.
	private static final int TICKS_TO_LOOK_AROUND_THE_HOUSE = 25;
	// As the flood counts a step: half a tick.
	private static final int TILES_RUN_A_TICK = 2;

	@Inject
	Client client;

	@Inject
	BakedFile bakedFile;

	@Inject
	ScheduledExecutorService executor;

	@Inject
	EventBus eventBus;

	@Inject
	Remembered remembered;

	@Inject
	ConfigManager configManager;

	@Getter
	volatile List<Fact> facts = List.of();
	List<Fact> factsOfTheClickedItem = List.of();
	int ticksSinceTheClick;
	WorldPoint tileLastTick;
	Fact patchStoodAt;
	int ticksAtThePatch;
	boolean aMenuOpened;
	int ticksLeftToLookAroundTheHouse;
	/** The last way into a house the player clicked led into their own. Inside, nothing else tells it from another's. */
	@Getter
	boolean ownHouseEnteredLast;
	int chatPromptLastSeen;

	public void start()
	{
		executor.execute(() -> facts = bakedFile.load(FACTS_FILE, Fact.class));
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		String clicked = Text.removeTags(event.getMenuTarget());
		String optionAndTarget = (event.getMenuOption() + " " + clicked).toLowerCase(Locale.ROOT);
		// Inside a house its exit portal is "Enter" too.
		boolean leavingAHouse = client.getTopLevelWorldView().isInstance() && optionAndTarget.contains(ENTER_PORTAL);
		if (!leavingAHouse && WAYS_INTO_THE_OWN_HOUSE.stream().anyMatch(optionAndTarget::contains))
		{
			ticksLeftToLookAroundTheHouse = TICKS_TO_LOOK_AROUND_THE_HOUSE;
			ownHouseEnteredLast = true;
		}
		else if (WAYS_INTO_ANOTHERS_HOUSE.stream().anyMatch(optionAndTarget::contains))
		{
			ticksLeftToLookAroundTheHouse = 0;
			ownHouseEnteredLast = false;
		}
		List<Fact> ofTheItem = facts.stream()
			.filter(fact -> fact.getItems().stream()
				.anyMatch(item -> client.getItemDefinition(item).getName().equals(clicked)))
			.collect(Collectors.toList());
		if (!ofTheItem.isEmpty())
		{
			factsOfTheClickedItem = ofTheItem;
			ticksSinceTheClick = 0;
		}
	}

	/**
	 * A friend's house asks the friend's name before the player arrives, also when the portal's question was answered
	 * by keyboard, which no click shows. Only a prompt that opens after the way in counts: the fairy ring's dial holds
	 * one open until after its Confirm, and RuneLite's own chat inputs use modes below 0.
	 */
	@Subscribe
	public void onVarClientIntChanged(VarClientIntChanged event)
	{
		if (event.getIndex() != VarClientID.MESLAYERMODE)
		{
			return;
		}
		int prompt = client.getVarcIntValue(VarClientID.MESLAYERMODE);
		boolean promptOpened = chatPromptLastSeen == 0 && prompt > 0;
		chatPromptLastSeen = prompt;
		if (promptOpened && ticksLeftToLookAroundTheHouse > 0 && !client.getTopLevelWorldView().isInstance())
		{
			ticksLeftToLookAroundTheHouse = 0;
			ownHouseEnteredLast = false;
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		String said = Text.removeTags(event.getMessage());
		for (Fact fact : facts)
		{
			if (fact.getLine() != null && said.contains(fact.getLine()))
			{
				learn(fact, 1);
			}
		}
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		for (Fact fact : facts)
		{
			if (fact.getShownBy().contains(event.getVarbitId()) && event.getValue() > 0
				&& fact.getNotWhileHeld().stream().noneMatch(this::isHeld))
			{
				learn(fact, 1);
			}
		}
	}

	private boolean isHeld(int item)
	{
		ItemContainer carried = client.getItemContainer(InventoryID.INV);
		ItemContainer worn = client.getItemContainer(InventoryID.WORN);
		return carried != null && carried.contains(item) || worn != null && worn.contains(item);
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		aMenuOpened |= event.getGroupId() == InterfaceID.MENU || event.getGroupId() == InterfaceID.MENU_NEW;
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		if (ticksLeftToLookAroundTheHouse > 0)
		{
			ticksLeftToLookAroundTheHouse--;
			lookAroundTheHouse();
		}
		if (aMenuOpened)
		{
			aMenuOpened = false;
			learnFromASpiritTreeMenu(client.getWidget(InterfaceID.MENU, ROWS_OF_THE_OLD_MENU));
			learnFromASpiritTreeMenu(client.getWidget(InterfaceID.MENU_NEW, ROWS_OF_THE_NEW_MENU));
		}
		WorldPoint tile = client.getLocalPlayer().getWorldLocation();
		boolean jumped = tileLastTick != null && tileLastTick.distanceTo(tile) > FURTHEST_STEP;
		tileLastTick = tile;
		if (jumped && ticksSinceTheClick < TICKS_A_TRIP_MAY_TAKE)
		{
			factsOfTheClickedItem.forEach(fact -> learnFromATrip(fact, tile));
			factsOfTheClickedItem = List.of();
		}
		ticksSinceTheClick++;
		lookAtThePatch(tile);
		facts.forEach(this::takeTheCountOfAnotherPlugin);
	}

	/**
	 * Each tick inside, the house as it stands then, and the walk from its exit portal to each piece: a later look sees
	 * the objects that came in since.
	 */
	private void lookAroundTheHouse()
	{
		Map<Integer, List<WorldPoint>> objects = client.getTopLevelWorldView().isInstance() ? objectsInTheScene() : Map.of();
		HOUSE_EXITS.stream()
			.map(objects::get)
			.filter(Objects::nonNull)
			.findFirst()
			.ifPresent(exit ->
			{
				whatTheHouseHas(facts, objects.keySet()).forEach(this::learn);
				walksFrom(stepsFrom(exit), facts, objects)
					.forEach((piece, ticks) -> learn(Fact.walkTo(piece.getName()), ticks, Remembered.Life.UNTIL_SEEN_AGAIN));
			});
	}

	/** Each object's id with the tiles it stands on: a large object is on each tile it covers. */
	private Map<Integer, List<WorldPoint>> objectsInTheScene()
	{
		return Stream.of(client.getTopLevelWorldView().getScene().getTiles())
			.flatMap(Stream::of)
			.flatMap(Stream::of)
			.filter(Objects::nonNull)
			.flatMap(tile -> Stream.concat(Stream.of(tile.getGameObjects()),
					Stream.of(tile.getWallObject(), tile.getDecorativeObject(), tile.getGroundObject()))
				.filter(Objects::nonNull)
				.map(object -> Map.entry(object.getId(), tile.getWorldLocation())))
			.collect(Collectors.groupingBy(Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
	}

	/**
	 * The steps from the exit portal to every tile of its floor a player can walk to, one step at a time where the
	 * scene's collision lets them: walls count, and a closed door blocks.
	 */
	private Map<WorldPoint, Integer> stepsFrom(List<WorldPoint> exit)
	{
		WorldView scene = client.getTopLevelWorldView();
		Map<WorldPoint, Integer> steps = new HashMap<>();
		Queue<WorldPoint> toStepFrom = new ArrayDeque<>(exit);
		toStepFrom.forEach(tile -> steps.put(tile, 0));
		while (!toStepFrom.isEmpty())
		{
			WorldPoint tile = toStepFrom.poll();
			for (int dx = -1; dx <= 1; dx++)
			{
				for (int dy = -1; dy <= 1; dy++)
				{
					WorldPoint next = tile.dx(dx).dy(dy);
					if (!steps.containsKey(next) && new WorldArea(tile, 1, 1).canTravelInDirection(scene, dx, dy))
					{
						steps.put(next, steps.get(tile) + 1);
						toStepFrom.add(next);
					}
				}
			}
		}
		return steps;
	}

	/**
	 * Each piece the steps reach: the fewest to a tile beside one of its objects, run, in ticks. A piece on another floor,
	 * or behind a closed door, has none.
	 */
	private static Map<Fact, Integer> walksFrom(Map<WorldPoint, Integer> steps, List<Fact> facts, Map<Integer, List<WorldPoint>> objects)
	{
		Map<Fact, Integer> walks = new HashMap<>();
		for (Fact piece : facts)
		{
			piece.getObjects().stream()
				.flatMap(object -> objects.getOrDefault(object, List.of()).stream())
				.flatMap(tile -> steps.entrySet().stream().filter(step -> tile.distanceTo(step.getKey()) <= 1))
				.mapToInt(Map.Entry::getValue)
				.min()
				.ifPresent(fewest -> walks.put(piece, (fewest + TILES_RUN_A_TICK - 1) / TILES_RUN_A_TICK));
		}
		return walks;
	}

	/** Every piece a house can have: 1 where one of its objects is among those seen, else 0. */
	static Map<Fact, Integer> whatTheHouseHas(List<Fact> facts, Set<Integer> objectsSeen)
	{
		return facts.stream()
			.filter(fact -> fact.getKind() == Fact.Kind.HOUSE_PIECE)
			.collect(Collectors.toMap(piece -> piece, piece -> Collections.disjoint(piece.getObjects(), objectsSeen) ? 0 : 1));
	}

	/** Item Charges and Item Charges Improved count charges; their saved count is the one the plugin goes by. */
	private void takeTheCountOfAnotherPlugin(Fact fact)
	{
		for (Fact.SavedCount saved : fact.getCountedBy())
		{
			Integer count = savedCount(saved);
			// Below 0 is their word for unknown or unlimited.
			if (count != null && count >= 0)
			{
				learn(fact, count);
			}
		}
	}

	/** One of them saves a count for each account, the other one for all accounts together. */
	private Integer savedCount(Fact.SavedCount saved)
	{
		Integer ofThisAccount = configManager.getRSProfileConfiguration(saved.getGroup(), saved.getKey(), Integer.class);
		return ofThisAccount != null ? ofThisAccount : configManager.getConfiguration(saved.getGroup(), saved.getKey(), Integer.class);
	}

	private void learnFromATrip(Fact fact, WorldPoint landedAt)
	{
		if (fact.getKind() == Fact.Kind.UNLOCK && (fact.getLanding() == null || fact.getLanding().contains(landedAt)))
		{
			learn(fact, 1);
		}
	}

	/** A spirit tree lists every tree the player planted, greyed out while it cannot be travelled to. */
	private void learnFromASpiritTreeMenu(Widget menu)
	{
		if (menu == null || menu.getDynamicChildren() == null)
		{
			return;
		}
		List<String> rows = Arrays.stream(menu.getDynamicChildren()).map(Widget::getText).collect(Collectors.toList());
		if (rows.stream().noneMatch(row -> row.endsWith(IN_EVERY_SPIRIT_TREE_MENU)))
		{
			return;
		}
		for (Fact fact : facts)
		{
			rows.stream()
				.filter(row -> fact.getNameInTheMenu() != null && Text.removeTags(row).endsWith(": " + fact.getNameInTheMenu()))
				.findFirst()
				.ifPresent(row -> learn(fact, row.contains(GREYED_OUT) ? 0 : 1));
		}
	}

	private void lookAtThePatch(WorldPoint tile)
	{
		Fact patch = facts.stream()
			.filter(fact -> fact.getKind() == Fact.Kind.PATCH && fact.getSeenIn().contains(tile))
			.findFirst()
			.orElse(null);
		ticksAtThePatch = patch == patchStoodAt ? ticksAtThePatch + 1 : 0;
		patchStoodAt = patch;
		if (patch != null && ticksAtThePatch >= TICKS_UNTIL_A_PATCH_IS_TOLD)
		{
			learn(patch, client.getVarbitValue(patch.getVarbit()) == patch.getValue() ? 1 : 0);
		}
	}

	private void learn(Fact fact, int value)
	{
		learn(fact.getName(), value, lifeOf(fact.getKind()));
	}

	// Each learning is saved, so what is known already is not learned again.
	private void learn(String name, int value, Remembered.Life life)
	{
		Remembered.Value known = remembered.values().get(name);
		if (known == null || known.getValue() != value)
		{
			remembered.learn(name, value, life);
		}
	}

	private static Remembered.Life lifeOf(Fact.Kind kind)
	{
		switch (kind)
		{
			case CHARGE:
				return Remembered.Life.UNTIL_NEXT_CHECKED;
			case PATCH:
			case HOUSE_PIECE:
				return Remembered.Life.UNTIL_SEEN_AGAIN;
			case SAID_FOR_THE_STEP:
				return Remembered.Life.FOR_A_STEP;
			default:
				return Remembered.Life.FOR_GOOD;
		}
	}
}
