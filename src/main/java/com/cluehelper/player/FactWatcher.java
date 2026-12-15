package com.cluehelper.player;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Fact;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.regex.*;
import java.util.stream.Collectors;
import javax.inject.*;
import net.runelite.api.Client;
import net.runelite.api.ItemContainer;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.*;
import net.runelite.client.eventbus.*;
import net.runelite.client.util.Text;

/**
 * Learns what the game does not tell: a charge from the line after "Check", an unlock from a line or from a trip
 * that worked, a grown tree from its patch. What to watch for is the baked list of facts.
 */
@Singleton
public class FactWatcher
{
	private static final String FACTS_FILE = "facts";
	private static final String CHECK = "Check";
	// A walk or a run moves the player two tiles a tick at most.
	private static final int FURTHEST_STEP = 2;
	// From the click on an item to its landing: a list to pick from and the longest teleport.
	private static final int TICKS_A_TRIP_MAY_TAKE = 30;
	// A check's line, and the Chronicle's after its trip, come in the tick of the click or the landing, or the next.
	private static final int TICKS_A_LINE_MAY_TAKE = 2;
	// On the first ticks in a region the patch's varbit can still speak of the region before.
	private static final int TICKS_UNTIL_A_PATCH_IS_TOLD = 3;
	// The list of places takes one of two forms, by the player's setting. Its rows are the children of these.
	private static final int ROWS_OF_THE_OLD_MENU = 3;
	private static final int ROWS_OF_THE_NEW_MENU = 9;
	// Every spirit tree's list has this place, and no other list of the same interface has.
	private static final String IN_EVERY_SPIRIT_TREE_MENU = "Tree Gnome Village";
	private static final String GREYED_OUT = "<col=5f5f5f>";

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

	volatile List<Fact> facts = List.of();
	List<Fact> factsOfTheClickedItem = List.of();
	int ticksSinceTheClick;
	WorldPoint tileLastTick;
	Fact patchStoodAt;
	int ticksAtThePatch;
	boolean aMenuOpened;

	public void start()
	{
		executor.execute(() -> facts = bakedFile.load(FACTS_FILE, Fact.class));
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
	}

	/** The count a charge's line gives, 1 for a line without a count, nothing for another line. */
	public static OptionalInt toldBy(String said, Fact fact)
	{
		Matcher told = Pattern.compile(fact.getLine()).matcher(said);
		if (!told.find())
		{
			return OptionalInt.empty();
		}
		return OptionalInt.of(told.groupCount() == 0 ? 1 : Integer.parseInt(told.group(1).replace(",", "")));
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		String clicked = Text.removeTags(event.getMenuTarget());
		List<Fact> ofTheItem = facts.stream()
			.filter(fact -> fact.getItems().stream()
				.anyMatch(item -> client.getItemDefinition(item).getName().equals(clicked)))
			.collect(Collectors.toList());
		if (!ofTheItem.isEmpty())
		{
			factsOfTheClickedItem = ofTheItem;
			// A check is no use: its line is awaited, and a jump after it is another teleport's.
			ticksSinceTheClick = event.getMenuOption().equals(CHECK) ? TICKS_A_TRIP_MAY_TAKE : 0;
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		String said = Text.removeTags(event.getMessage());
		for (Fact fact : facts)
		{
			// A line as "The amulet has 9,882 charges." is of the item that was clicked.
			boolean mayBeOfThisFact = fact.getItems().isEmpty() || factsOfTheClickedItem.contains(fact);
			if (fact.getLine() != null && mayBeOfThisFact)
			{
				toldBy(said, fact).ifPresent(count -> learn(fact, count));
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
			ticksSinceTheClick = TICKS_A_TRIP_MAY_TAKE;
		}
		else if (++ticksSinceTheClick > TICKS_A_TRIP_MAY_TAKE + TICKS_A_LINE_MAY_TAKE)
		{
			factsOfTheClickedItem = List.of();
		}
		lookAtThePatch(tile);
	}

	private void learnFromATrip(Fact fact, WorldPoint landedAt)
	{
		Remembered.Value known = remembered.values().get(fact.getName());
		if (fact.getKind() == Fact.Kind.CHARGE && known != null)
		{
			learn(fact, known.getValue() - 1);
		}
		else if (fact.getKind() == Fact.Kind.UNLOCK && (fact.getLanding() == null || fact.getLanding().contains(landedAt)))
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

	// Each learning is saved, so what is known already is not learned again.
	private void learn(Fact fact, int value)
	{
		Remembered.Value known = remembered.values().get(fact.getName());
		if (known == null || known.getValue() != value)
		{
			remembered.learn(fact.getName(), value, lifeOf(fact.getKind()));
		}
	}

	private static Remembered.Life lifeOf(Fact.Kind kind)
	{
		switch (kind)
		{
			case CHARGE:
				return Remembered.Life.UNTIL_NEXT_CHECKED;
			case PATCH:
				return Remembered.Life.UNTIL_SEEN_AGAIN;
			default:
				return Remembered.Life.FOR_GOOD;
		}
	}
}
