package com.cluehelper.show;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.Guide;
import com.cluehelper.guide.MoveClicks;
import com.cluehelper.model.Target;
import com.cluehelper.route.Routes;
import com.cluehelper.show.MenuMarks.Clickable;
import com.cluehelper.show.PartFinder.Part;
import com.cluehelper.step.SceneFinder;
import java.util.*;
import java.util.stream.*;
import javax.inject.*;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.coords.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.eventbus.*;
import net.runelite.client.util.Text;

/**
 * Finds in the scene and the interfaces what the guide has the player click. Once a tick, and in the interfaces also
 * where the player may have opened another one since: the frames until the next time use what it found.
 */
@Singleton
public class TargetFinder
{
	private static final float AFTER_THE_GUIDE = -5;
	/** From the click on an emote until it counts for the step. */
	private static final int TICKS_AN_EMOTE_TAKES = 6;
	/** By what it moves, which the lines of the list lie in. */
	private static final Map<Integer, Integer> SCROLLBARS = Map.of(
		InterfaceID.FairyringsLog.CONTENTS, InterfaceID.FairyringsLog.SCROLLBAR,
		InterfaceID.Music.SCROLLABLE, InterfaceID.Music.SCROLLBAR,
		InterfaceID.Emote.SCROLLABLE, InterfaceID.Emote.SCROLLBAR,
		InterfaceID.TelenexusTeleport.SCROLLING1, InterfaceID.TelenexusTeleport.SCROLLBAR1,
		InterfaceID.Menu.LJ_LAYER1, InterfaceID.Menu.LJ_SCROLL_BAR,
		InterfaceID.CharteringMenuSide.LIST_CONTENT, InterfaceID.CharteringMenuSide.LIST_SCROLLER,
		InterfaceID.Minigames.MINIGAMES, InterfaceID.Minigames.SCROLLBAR);

	@Inject
	EventBus eventBus;

	@Inject
	Client client;

	@Inject
	ClueHelperConfig config;

	@Inject
	Guide guide;

	@Inject
	PartFinder partFinder;

	@Inject
	LeftClicks leftClicks;

	@Inject
	MoveClicks moveClicks;

	@Inject
	SceneFinder sceneFinder;

	@Getter
	List<Found> found = List.of();

	@Getter
	List<Part> parts = List.of();

	/** What the next click lets the player press. Null for nothing, as where a left click makes the pick itself. */
	@Getter
	String hotkey;

	boolean mayAnotherBeOpen;

	/** The item whose act was clicked since the tick: that is under way. Null for none. */
	Widget actedOn;

	/** The tick of the last click on each emote, by its name. */
	final Map<String, Integer> emotesClicked = new HashMap<>();

	/** The next click is a pick by name. Another plugin may draw what has it after the tick: it is looked for each frame. */
	boolean isAPickAwaited;

	public void start()
	{
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
		forget();
	}

	@Subscribe(priority = AFTER_THE_GUIDE)
	public void onWayAnswered(Routes.WayAnswered answered)
	{
		onGameTick(null);
	}

	@Subscribe(priority = AFTER_THE_GUIDE)
	public void onGameTick(GameTick tick)
	{
		actedOn = null;
		Guide.Shown shown = guide.getShown();
		if (shown == null || !config.highlight())
		{
			forget();
			return;
		}
		Guide.Entry now = leftToClick(shown);
		found = Stream.of(now == null ? null : now.getTarget(), shown.getCrossing() == null ? null : shown.getCrossing().getRow().getTarget())
			.filter(Objects::nonNull)
			.map(this::find)
			.flatMap(Optional::stream)
			.collect(Collectors.toList());
		findParts(now);
	}

	/** Not one that is found already: some doors are crossings of the route. */
	void findTheDoorsOn(List<WorldPoint> way)
	{
		if (config.highlight())
		{
			Set<TileObject> marked = found.stream().map(Found::getObject).collect(Collectors.toSet());
			found = Stream.concat(found.stream(), sceneFinder.shutDoorsOn(way).filter(door -> !marked.contains(door)).map(this::foundDoor))
				.collect(Collectors.toList());
		}
	}

	private Found foundDoor(TileObject door)
	{
		String option = sceneFinder.wayThrough(door).orElseThrow();
		return found(null, door, null, Target.builder().option(option).build(), leftClicks.isOnTop(door, List.of(option)));
	}

	private Guide.Entry leftToClick(Guide.Shown shown)
	{
		return shown == null || !config.highlight() || moveClicks.isUnderWay(shown.getMove()) ? null : shown.getNow();
	}

	private void findParts(Guide.Entry now)
	{
		mayAnotherBeOpen = false;
		Target target = now == null ? null : now.getTarget();
		hotkey = now == null ? null : now.getSubStep().hotkey();
		isAPickAwaited = target != null && (target.getChoice() != null || target.getMinigame() != null);
		List<Part> before = parts;
		parts = now == null ? List.of() : guide.getShown().actsToMark()
			.filter(act -> !isAnEmoteUnderWay(act.getTarget()))
			.flatMap(act -> partFinder.find(act).stream())
			.distinct()
			.filter(part -> part.getWidget() != actedOn)
			.collect(Collectors.toList());
		if (hotkey != null && isThePickALeftClick(target))
		{
			hotkey = null;
		}
		parts.stream().filter(part -> !before.contains(part)).forEach(part -> scrollTo(part.getWidget()));
	}

	/** Clicked, and it may still count. One that did not is to be done again. */
	private boolean isAnEmoteUnderWay(Target target)
	{
		Integer clickedAt = target == null ? null : emotesClicked.get(target.getEmote());
		return clickedAt != null && client.getTickCount() - clickedAt <= TICKS_AN_EMOTE_TAKES;
	}

	/** As the last place of a jewellery box, or one the player put on top of an item's menu. */
	private boolean isThePickALeftClick(Target target)
	{
		List<String> picks = target.picks().collect(Collectors.toList());
		return parts.stream().anyMatch(part -> leftClicks.isOnTop(part.getWidget(), picks))
			|| found.stream().anyMatch(thing -> thing.getNpc() != null ? leftClicks.isOnTop(thing.getNpc(), picks) : leftClicks.isOnTop(thing.getObject(), picks));
	}

	/** A tab opened by its key as well, which is no click. */
	@Subscribe
	public void onVarClientIntChanged(VarClientIntChanged change)
	{
		mayAnotherBeOpen |= change.getIndex() == VarClientID.TOPLEVEL_PANEL;
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked click)
	{
		mayAnotherBeOpen = true;
		if (click.getParam1() == InterfaceID.Emote.CONTENTS)
		{
			emotesClicked.put(Text.removeTags(click.getMenuTarget()), client.getTickCount());
		}
		Guide.Entry now = leftToClick(guide.getShown());
		if (now != null && now.getWhere() == null)
		{
			parts.stream()
				.filter(part -> part.getItem() > 0 && part.isOn(click.getMenuEntry()) && Target.isAnyOf(click.getMenuEntry(), part.getWords(), client))
				.forEach(part -> actedOn = part.getWidget());
		}
	}

	/** Not at the click itself: the game shows what it opens only after it. */
	@Subscribe
	public void onBeforeRender(BeforeRender frame)
	{
		if (mayAnotherBeOpen || isAPickAwaited)
		{
			findParts(leftToClick(guide.getShown()));
		}
	}

	/**
	 * To the middle, as near as the list goes, and to between two of its lines where both are marked. Only when the line
	 * comes to be marked, so that the player can scroll on.
	 */
	private void scrollTo(Widget line)
	{
		int top = (int) parts.stream().map(Part::getWidget)
			.filter(marked -> marked.getParentId() == line.getParentId())
			.mapToInt(Widget::getRelativeY)
			.average().orElseThrow();
		Stream.iterate(line, Objects::nonNull, Widget::getParent)
			.filter(list -> SCROLLBARS.containsKey(list.getId()) && list.getScrollHeight() > list.getHeight())
			.forEach(list -> client.runScript(ScriptID.UPDATE_SCROLLBAR, SCROLLBARS.get(list.getId()), list.getId(),
				top - (list.getHeight() - line.getHeight()) / 2));
	}

	private void forget()
	{
		found = List.of();
		findParts(null);
	}

	/** What was found belongs to the scene that goes. */
	@Subscribe
	public void onGameStateChanged(GameStateChanged change)
	{
		if (change.getGameState() != GameState.LOGGED_IN)
		{
			forget();
		}
	}

	/** Empty where none is loaded, and where it does not show now. */
	public Optional<Found> find(Target target)
	{
		return sceneFinder.npcOf(target).map(npc -> found(npc, null, null, target, leftClicks.isOnTop(npc, target.wordsOnTheThing())))
			.or(() -> sceneFinder.objectOf(target).map(object -> found(null, object, null, target, leftClicks.isOnTop(object, target.wordsOnTheThing()))))
			.or(() -> sceneFinder.itemOf(target).map(lying -> found(null, lying.getPile(), lying.getItem(), target, true)));
	}

	/** A thing an item is used on is never a left click: the item is clicked first. */
	private Found found(NPC npc, TileObject object, TileItem item, Target target, boolean isOnTop)
	{
		List<String> words = target.wordsOnTheThing();
		boolean isUsedWithAnItem = target.getItems() != null;
		boolean isShut = npc == null && item == null && sceneFinder.isToBeOpenedFirst(object, words);
		return new Found(npc, object, item, target, words, !isUsedWithAnItem && isOnTop, isUsedWithAnItem || isShut);
	}

	/** An NPC, an object, or an item on the ground with the pile it lies in as the object. What it is not is null. */
	@Value
	public static class Found implements Clickable
	{
		NPC npc;
		TileObject object;
		TileItem item;
		Target target;
		List<String> words;
		boolean leftClick;
		/** Clicked first is the item to use on it, or its "Open". */
		boolean readiedFirst;

		@Override
		public int getId()
		{
			return npc != null ? npc.getId() : item != null ? item.getId() : object.getId();
		}

		@Override
		public boolean isOn(MenuEntry entry)
		{
			if (npc != null)
			{
				return entry.getNpc() == npc;
			}
			LocalPoint middle = object.getLocalLocation();
			Point at = object instanceof GameObject ? ((GameObject) object).getSceneMinLocation() : new Point(middle.getSceneX(), middle.getSceneY());
			return entry.getIdentifier() == getId() && entry.getParam0() == at.getX() && entry.getParam1() == at.getY();
		}
	}
}
