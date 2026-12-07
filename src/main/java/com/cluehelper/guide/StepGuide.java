package com.cluehelper.guide;

import com.cluehelper.memory.*;
import com.cluehelper.player.*;
import com.cluehelper.route.*;
import com.cluehelper.step.*;
import com.cluehelper.transport.CatalogRow;
import com.cluehelper.transport.Category;
import com.cluehelper.transport.MenuLine;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.inject.*;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.coords.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.*;
import net.runelite.client.util.Text;
import com.cluehelper.step.SubStep.Kind;
import static java.util.stream.Collectors.*;

/**
 * Client thread only. While a teleport or book change is under way, a new route waits: the cast spends runes or starts
 * a cooldown, which re-plans from the old tile before the landing.
 */
@Singleton
public class StepGuide
{
	static final String KEEP_GOING = "Keep going: ";
	/** An object's own location and the tile a click on it names can differ by its size. */
	private static final int TASK_OBJECT_TILES = 2;

	private static final int OBJECT_REFRESH_TICKS = 5;
	private static final String MINE_OPTION = "Mine";
	/** What the rocks of the mining tasks turn into once mined: most ores' shared forms, Prifddinas's and nickel's own. */
	private static final Set<Integer> DEPLETED_ROCKS = Set.of(ObjectID.ROCKS1, ObjectID.ROCKS2, ObjectID.ROCKS3,
		ObjectID.PRIF_MINE_ROCKS1_EMPTY, ObjectID.NICKELROCK1_EMPTY);
	/** How far from the walk's goal, or from the player at the act, a depleted rock still counts as one of the task's. */
	private static final int DEPLETED_ROCK_TILES = 10;
	private static final String HOP_WARNING = "Every rock here is mined: hop worlds";
	/** The counts the bank's menu offers as an option of their own. */
	private static final Set<Integer> BANK_COUNTS = Set.of(1, 5, 10);
	/** A bank node sits on the walkable tile in front of its booth, chest or banker. */
	private static final int BANK_TILES = 3;
	/** An exit's object stands beside the tile it is taken from; a staircase spans a few tiles. */
	private static final int EXIT_OBJECT_TILES = 3;
	/** How far from its boarding tile a ride's NPC may stand. */
	private static final int RIDE_NPC_TILES = 8;
	/** A chained fairy code's next ring is the one it lands at: a player this far off has left the chain. */
	private static final int CHAIN_RING_TILES = 10;
	/**
	 * Core's tile can be on another floor than its NPC (Donovan stands upstairs, his tile is on the ground floor), so a
	 * reached act stays while the player is this close to a target on any plane.
	 */
	private static final int STAY_AT_ACT_TILES = 20;
	/** How far a floor up or down weighs against tiles on the same floor when picking the nearest place. */
	private static final int OTHER_FLOOR_TILES = 50;
	/** In scene-walk tiles: 20 ticks of running. */
	private static final int ARRIVED_WALK_TILES = 40;
	/** Part way in, the line leads on to where the way ends when that is this close on this floor (the cavern, not the pyramid's top). */
	private static final int PART_WAY_LINE_TILES = 60;
	static final String ATTACK = "Attack";
	private static final String TALK_TO = "Talk to ";

	@Inject
	Client client;
	@Inject
	RoutePlanner routes;
	@Inject
	PlayerModel player;
	@Inject
	BankMemory bankMemory;
	@Inject
	WayInMemory wayInMemory;
	@Inject
	MenuLines menuLines;
	@Inject
	RowTargets rowTargets;
	@Inject
	GearActs gearActs;
	@Inject
	TaskActs taskActs;
	@Inject
	StepHighlights stepHighlights;
	@Inject
	ActWatcher actWatcher;
	@Inject
	StepNeeds stepNeeds;
	@Inject
	SubSteps subSteps;
	@Inject
	SceneObjects sceneObjects;
	@Inject
	AbyssObstacles abyssObstacles;
	@Inject
	LeftClicks leftClicks;
	@Inject
	DepositReminder deposit;
	@Inject
	ObeliskDestination obelisk;
	@Inject
	TravelWatcher travel;

	final List<Runnable> listeners = new CopyOnWriteArrayList<>();
	Runnable unregister;
	@Getter
	Route route;
	@Getter
	Step routeStep;
	/** When the guided step began: an act's event counts from then. */
	int stepSince = ActWatcher.NEVER;
	String actReachedStepKey;
	@Getter
	List<SubStep> steps = List.of();
	int index;
	WorldPoint lastTile;
	/** Where the player stood before the last teleport. */
	WorldPoint jumpedFrom;
	/** The step whose task the player has started on its object (a pyre built, a net trap set), or null. */
	String taskStartedKey;
	/** The step whose items went into an object (the mangled bones, into the pyre ship): it finishes there. */
	String spentStepKey;
	/** The clicked object's tile, for {@link #taskStartedKey}. */
	WorldPoint taskStartedAt;
	/** A route that came while a teleport was under way, followed once it lands. */
	Waiting waiting;
	/** While an enemy attacks during a dig or an emote. */
	Fight fight;
	/** The sub-step a drop to pick up stands in for, back if the drop goes unpicked (despawned, or taken by another player). */
	SubStep beforePickUp;
	SubStep dropPickUp;
	boolean onActTile;
	/** The list was built at the step: its acts, maybe after a walk back to a STASH. */
	boolean actsListed;
	/** Where a chained fairy code landed with more codes to dial; null otherwise. */
	WorldPoint chainLanding;
	/** After a talk that hands over a puzzle or light box: open it, solve it, then talk again. */
	SubStep boxView;
	/** Ground items to pick up now, by tile. */
	@Getter
	List<WorldPoint> pickUpTiles = List.of();
	@Getter
	Highlights highlights = Highlights.NONE;
	/**
	 * Each item this bank visit asked to withdraw, with the count wanted: a new plan drops an item once it is carried, and
	 * its count still shows as done.
	 */
	final Map<Integer, Integer> wantedThisVisit = new HashMap<>();
	SceneHighlights scene = SceneHighlights.NONE;

	public void start()
	{
		unregister = routes.addListener(this::onPlan);
		routes.holdWhile(() -> travel.isUnderway(getCurrent()) || isMidChain() || isTaskAwaitingClue());
	}

	public void stop()
	{
		if (unregister != null)
		{
			unregister.run();
			unregister = null;
		}
		clear();
	}

	/** Items owed to a STASH unit are the last account's. */
	public void onProfileChanged()
	{
		deposit.clear();
	}

	/** Listeners run on the client thread. */
	public Runnable addListener(Runnable listener)
	{
		listeners.add(listener);
		return () -> listeners.remove(listener);
	}

	/** While an enemy attacks during a dig or an emote, the fight; after it, the act again. */
	public SubStep getCurrent()
	{
		if (fight != null)
		{
			return fight.getView();
		}
		return boxView != null ? boxView : listedAt(index);
	}

	/** The sub-step listed after the current one, even an act {@link #getNext} skips for reading as the walk does. */
	public SubStep getListedNext()
	{
		return listedAt(index + 1);
	}

	/**
	 * During a fight, the act to do again. Past a bank stop, what follows its task, which the stop shows already. A gear
	 * act names the pieces carried for it now, as it will once current.
	 */
	public SubStep getNext()
	{
		if (fight != null && fight.getAgain() != null)
		{
			return fight.getAgain();
		}
		SubStep listed = listedAt(index);
		int at = index + 1;
		while (listed != null && listedAt(at) != null && (listedAt(at).getText().equals(listed.getText()) || isDonePreparation(listedAt(at))))
		{
			at++;
		}
		SubStep next = listedAt(at);
		return next == null ? null : gearActs.refresh(next, routeStep);
	}

	/**
	 * Items built into an object by one of the step's own acts (the bones into the pyre ship) are not fetched again: the
	 * step finishes where they went, whatever a new plan says.
	 */
	private void noteItemsSpent(SubStep done)
	{
		boolean spent = done.getKind() == Kind.ACT && done.getDone() == SubStep.Done.ITEMS_GONE && routeStep != null
			&& routeStep.getData().getBeforeActs().stream().anyMatch(before -> before.getDone() == SubStep.Done.ITEMS_GONE
				&& before.getText().equals(done.getText()));
		if (spent)
		{
			spentStepKey = routeStep.getKey();
		}
	}

	/** Gear already on, or an item already held: passed over at once when reached, so not shown next. */
	private boolean isDonePreparation(SubStep sub)
	{
		return sub.getKind() == Kind.ACT && sub.isPreparation() && isActDone(sub);
	}

	/** The listed sub-step at {@code at}, or null past the end. */
	private SubStep listedAt(int at)
	{
		return at < steps.size() ? steps.get(at) : null;
	}

	/**
	 * The item used on the outlined objects: a way in's carried one (a rope on the crevice), or a planting task's seed
	 * drawn on its patches; -1 for none.
	 */
	public int getItemUsedOnObjects()
	{
		if (highlights.getUsedItem() >= 0 || !isPlantingPatch())
		{
			return highlights.getUsedItem();
		}
		return routeStep.getData().getPlantItems().stream().findFirst().orElse(-1);
	}

	/** A warning for the box: to hop worlds when a mining task's rocks are all mined, else {@link #prayerWarning}. */
	public String getWarning()
	{
		return isRockDepleted() ? HOP_WARNING : prayerWarning();
	}

	/** Every rock of a mining task is mined: the highlighted object is the nearest depleted one. */
	public boolean isRockDepleted()
	{
		return scene.isDepleted() && !scene.getObjects().isEmpty();
	}

	/**
	 * While a prayer task is left and the prayer book's filters hide its prayer, a warning naming it; null otherwise. The
	 * prayer's button is found by its name: the book's component order isn't the prayers' order.
	 */
	private String prayerWarning()
	{
		Prayer prayer = routeStep == null ? null : routeStep.getData().getPrayer();
		if (prayer == null || !Stages.taskLeft(routeStep))
		{
			return null;
		}
		Widget button = Widgets.named(client.getWidget(InterfaceID.Prayerbook.UNIVERSE), prayer.name());
		boolean hidden = button != null && button.isSelfHidden();
		return hidden ? Text.removeTags(button.getName()) + " is hidden by your prayer filters" : null;
	}

	/** A planting task's patches, or the walk to them: outlined as ground, as the objects an item is used on are. */
	public boolean isPlantingPatch()
	{
		return isAtOrToTask(getCurrent()) && routeStep != null && routeStep.getData().isPlants();
	}

	/** How many of the item one use takes: a patch is planted with three seeds. */
	public int getItemUsedOnObjectsQuantity(int itemId)
	{
		return routeStep == null ? 1 : routeStep.getData().getAmounts().getOrDefault(itemId, 1);
	}

	/** A task's act, or the walk to it: the patch is outlined from the walk on, as at the task. */
	private boolean isAtOrToTask(SubStep current)
	{
		SubStep next = listedAt(index + 1);
		return current != null && (current.isTask() || current.getKind() == Kind.WALK && next != null && next.isTask());
	}

	/**
	 * Walking to a located teleport's object or NPC (Renu, a spirit tree): like a bank, it is outlined from the walk on
	 * and the line leads to it.
	 */
	public boolean isApproach()
	{
		SubStep current = getCurrent();
		SubStep next = getNext();
		boolean toTeleport = next != null && next.getKind() == Kind.TELEPORT && next.getRow().isLocated();
		return current != null && current.getKind() == Kind.WALK && (!current.getNpcIds().isEmpty() || toTeleport);
	}

	/** A staircase, ladder, door or NPC that is the way out or in: outlined and walked to like a bank. */
	public boolean isExit()
	{
		SubStep current = getCurrent();
		return current != null && (current.getKind() == Kind.EXIT || current.getKind() == Kind.ENTER);
	}

	public List<TileObject> getHighlightObjects()
	{
		return scene.getObjects();
	}

	public List<TileObject> getFillObjects()
	{
		return scene.getFillObjects();
	}

	public List<NPC> getFillNpcs()
	{
		return onlyFought(scene.getFillNpcs());
	}

	public List<NPC> getHighlightNpcs()
	{
		return onlyFought(scene.getNpcs());
	}

	/** While the player fights one of them (the dust devil to slay), the others are no longer the way on. */
	private List<NPC> onlyFought(List<NPC> npcs)
	{
		Player self = client.getLocalPlayer();
		Actor target = self == null ? null : self.getInteracting();
		NPC fought = target instanceof NPC && npcs.contains(target) ? (NPC) target
			: npcs.stream().filter(npc -> self != null && npc.getInteracting() == self).findFirst().orElse(null);
		return fought == null ? npcs : List.of(fought);
	}

	/** An interface option the task picks and its confirm button, outlined while the interface is open. */
	public List<Widget> getHighlightChoice()
	{
		return taskActs.choice(getCurrent(), routeStep);
	}

	Widget getListedTablet()
	{
		return taskActs.listedTablet(getCurrent(), routeStep);
	}

	private void onPlan(Plan plan)
	{
		PlanStart start = routes.getStart();
		Step step = routes.travelStep();
		boolean noWalk = start != null && start.getKind() == PlanStart.Kind.TELEPORT_ONLY;
		boolean partWay = start != null && step != null && step.getData().getWayIn() != null
			&& step.getData().getWayIn().isPartWay(start.getTile());
		SubStep goIn = noWalk || partWay ? SubSteps.goingIn(step, start.getTile()) : null;
		boolean inside = noWalk && goIn == null && isInsideWayIn(step, start.getTile());
		if (goIn != null || inside)
		{
			listWayIn(step, goIn);
			return;
		}
		Route committed = routes.getCommitted();
		if (isPlannedBeforeJump(start) || isPlannedBeforeGoingIn(step, committed))
		{
			return;
		}
		boolean sameStep = step != null && routeStep != null && step.getKey().equals(routeStep.getKey());
		boolean bankedTaskUnderway = committed != null && committed.isBanked() && sameStep && isTaskUnderway();
		boolean stepSpent = sameStep && step.getKey().equals(spentStepKey);
		if (bankedTaskUnderway || stepSpent)
		{
			return;
		}
		if (travel.isUnderway(getCurrent()))
		{
			waiting = new Waiting(committed, player.getPosition().getTile());
			return;
		}
		follow(committed);
	}

	/** On a way in with no walk nodes (the Agility Pyramid's course and top): keep going, never teleport out. */
	private void listWayIn(Step step, SubStep goIn)
	{
		if (route != null || routeStep == null || !routeStep.getKey().equals(step.getKey()) || steps.isEmpty())
		{
			route = null;
			beginStep(step);
			actsListed = false;
			steps = withRememberedWayIn(inWayIn(step, goIn), step);
			index = 0;
			updateHighlights();
			refreshObjects();
			notifyListeners();
		}
	}

	/** The task's spell cast on one of its items (the ensouled head): the head is spent, the task goes on where it was cast. */
	private boolean isTaskCastItem(int itemId)
	{
		StepIndex.Cast cast = routeStep == null ? null : routeStep.getData().getCast();
		return cast != null && itemId > 0 && cast.getOn().contains(itemId) && client.isWidgetSelected();
	}

	/** A task done with its own items (logs lit), begun on one of them: they are gone before core marks the task done. */
	private boolean usesTaskItem(SubStep current, int itemId)
	{
		return current != null && current.isTask() && routeStep != null && itemId > 0
			&& StepHighlights.isStepItem(routeStep, itemId);
	}

	private boolean isTaskObject(int objectId)
	{
		return routeStep != null && routeStep.getStages().stream()
			.anyMatch(stage -> stage.getKind() == Stage.Kind.TASK && sceneObjects.isFormOf(objectId, stage.getObjectIds()));
	}

	/**
	 * Once the task is under way, only the object it was begun on: a net trap's tree is no young tree any more, and the
	 * next young tree is not where the catch comes. A planting task keeps every patch: nearby keeps only part of an
	 * L-shaped one.
	 */
	private List<TileObject> whereTaskBegan(List<TileObject> objects)
	{
		if (!isTaskUnderway() || taskStartedAt == null || routeStep.getData().isPlants())
		{
			return objects;
		}
		return objects.stream().filter(object -> object.getWorldLocation().distanceTo(taskStartedAt) <= TASK_OBJECT_TILES)
			.collect(toUnmodifiableList());
	}

	/**
	 * A task begun on its object goes on there, not back to a bank: its items are in the object now (the pyre logs, built
	 * into the pyre), so the step's needs no longer read as carried.
	 */
	private boolean isTaskUnderway()
	{
		SubStep current = getCurrent();
		return current != null && current.isTask() && routeStep != null && routeStep.getKey().equals(taskStartedKey);
	}

	/**
	 * A making task whose worked-on items are spent with no product carried made something else (another tablet at the
	 * lectern): the task starts over, from the bank.
	 */
	private boolean isMadeWrong(Step step)
	{
		List<StepIndex.Making> making = step.getData().getMaking();
		Set<Integer> carried = player.carriedIds();
		boolean makesProduct = making.stream().anyMatch(part -> part.getMake() >= 0);
		boolean workedOnCarried = making.stream()
			.anyMatch(part -> !part.getItems().isEmpty() && part.getItems().get(0).stream().anyMatch(carried::contains));
		boolean productCarried = making.stream().anyMatch(part -> carried.contains(part.getMake()));
		return makesProduct && !workedOnCarried && !productCarried;
	}

	/**
	 * A task begun whose stage the clue still lists: its items are spent before the clue moves on, and a plan now would
	 * send the player back to the bank for more.
	 */
	private boolean isTaskAwaitingClue()
	{
		Step clue = routes.travelStep();
		return isTaskUnderway() && clue != null && clue.getKey().equals(taskStartedKey)
			&& clue.getStages().stream().anyMatch(stage -> stage.getKind() == Stage.Kind.TASK);
	}

	/**
	 * A plan searched while a teleport was cast, from where it started, lands after it: its start's items are spent
	 * (the spell's runes) and its first leg is behind the player. The plan from the landing follows. A plan in before this
	 * tick's jump is noted (a trapdoor) jumped from the last tile.
	 */
	private boolean isPlannedBeforeJump(PlanStart start)
	{
		WorldPoint here = player.getPosition().getTile();
		WorldPoint from = PositionRules.teleported(lastTile, here) ? lastTile : jumpedFrom;
		return start != null && from != null && !PositionRules.teleported(start.getTile(), from)
			&& PositionRules.teleported(start.getTile(), here);
	}

	/** Call from a PostMenuSort handler that runs after Menu Entry Swapper's. */
	public void onPostMenuSort()
	{
		if (client.isMenuOpen() || client.isKeyPressed(KeyCode.KC_SHIFT) || client.isWidgetSelected())
		{
			return;
		}
		MenuEntry[] entries = client.getMenu().getMenuEntries();
		if (entries.length > 0 && leftClicks.learn(entries[entries.length - 1]))
		{
			highlights = stepHighlights.withItemFill(highlights, getCurrent());
			scene = withFills(scene);
		}
	}

	/** Call from a GameTick handler that runs after the planner's. */
	public void onGameTick()
	{
		WorldPoint tile = player.getPosition().getTile();
		wayInMemory.onTick(wayInOf(routeStep), tile);
		boolean jumped = PositionRules.teleported(lastTile, tile);
		WorldPoint from = lastTile;
		lastTile = tile;
		if (jumped)
		{
			jumpedFrom = from;
			actReachedStepKey = null;
			// A new scene (out of a cave) is searched at once, not on the slow refresh
			scene = SceneHighlights.NONE;
		}
		travel.onGameTick(getCurrent(), jumped);
		obelisk.onGameTick(getCurrent());
		// Before the early returns below: a follow on every tick near the step would starve them (a deposit never seen)
		actWatcher.onGameTick(routeStep);
		deposit.onGameTick(tile);
		if (isTaskUnderway() && isMadeWrong(routeStep))
		{
			taskStartedKey = null;
		}
		if (waiting != null && !travel.isUnderway(getCurrent()))
		{
			Waiting next = waiting;
			boolean stale = PositionRules.teleported(next.getFrom(), tile);
			waiting = null;
			if (!stale)
			{
				follow(next.getRoute());
				return;
			}
		}
		if (routeStep != null && !actsListed && !itemsFirst(route, routeStep) && arrived(routeStep))
		{
			follow(route);
			return;
		}
		boolean changed = advance(tile);
		changed |= refreshFight();
		changed |= refreshOnActTile(tile);
		changed |= refreshBox();
		changed |= obelisk.takeChanged();
		changed |= keyFromOpenList();
		changed |= rewriteCurrent(tile);
		travel.checkRefusals(getCurrent());
		show(changed);
	}

	/**
	 * The current sub-step's rewrites, made in this order on every tick and on every new list. The ground items to pick up
	 * start out none, and the one rewrite that has some sets them.
	 */
	private boolean rewriteCurrent(WorldPoint tile)
	{
		pickUpTiles = List.of();
		boolean changed = partWayIn(tile);
		changed |= dropToPickUp();
		changed |= pickUpForAct(tile);
		changed |= refreshCurrent();
		changed |= showMaking();
		return changed;
	}

	/** The bank sub-step ends the frame the bank opens, not a tick later, so the withdraw guidance shows with the bank. */
	public void onWidgetLoaded(WidgetLoaded event)
	{
		if (event.getGroupId() == InterfaceID.BANKMAIN)
		{
			wantedThisVisit.clear();
			show(advance(lastTile) | refreshOnActTile(lastTile));
		}
	}

	private void show(boolean changed)
	{
		if (changed)
		{
			updateHighlights();
		}
		refreshObjects();
		highlights = stepHighlights.refreshed(highlights, getCurrent(), routeStep);
		if (changed)
		{
			notifyListeners();
		}
	}

	private void refreshObjects()
	{
		SubStep current = withClueTileObject(getCurrent());
		boolean bank = current != null && current.getKind() == Kind.BANK;
		SubStep next = objectActAfterWalk(current);
		boolean coresOwn = next != null && isCoresOwnObject(next);
		SubStep ahead = coresOwn ? null : next;
		SubStep coresAhead = coresOwn && next.getOption() != null ? next : null;
		SubStep optionOf = ahead != null ? ahead : coresAhead != null ? coresAhead : current;
		List<String> option = optionPath(optionOf);
		if (ahead != null)
		{
			highlights = highlights.toBuilder().objectOption(ahead.getOption()).build();
		}
		MenuTarget target = outlineTarget(current, ahead, option);
		MenuTarget optionTarget = coresAhead == null ? target
			: MenuTarget.builder().path(option).objectIds(coresAhead.getObjectIds()).build();
		boolean ownOption = !option.isEmpty() && highlights.getMenuTarget() == MenuTarget.NONE;
		highlights = highlights.toBuilder().optionTarget(ownOption ? optionTarget : MenuTarget.NONE).build();
		if (current != null && current.getKind() == Kind.WITHDRAW)
		{
			highlights = highlights.toBuilder().optionTarget(withdrawOptions(current)).build();
			current.getBankItems().forEach(id -> wantedThisVisit.put(id, current.getCarriedAfterBank().getOrDefault(id, 1)));
		}
		boolean nothingToOutline = target.getObjectIds().isEmpty() && target.getNpcIds().isEmpty() && target.getNpcNames().isEmpty();
		if (nothingToOutline && !bank || isCoresOwnObject(current))
		{
			scene = scene.toBuilder().objects(List.of()).npcs(List.of()).fillObjects(List.of()).fillNpcs(List.of()).build();
			return;
		}
		int tick = client.getTickCount();
		boolean nothingYet = scene.isEmpty() && scene.getEmptySearches() < OBJECT_REFRESH_TICKS;
		boolean npcGone = scene.getNpcs().stream().anyMatch(npc -> !sceneObjects.isLoaded(npc));
		if (scene.getFoundTick() == ActWatcher.NEVER || nothingYet || npcGone || tick - scene.getFoundTick() >= OBJECT_REFRESH_TICKS)
		{
			scene = searchScene(current, target, bank, tick);
			if (!bank)
			{
				addCrewToMenuTarget(target, scene.getNpcs());
			}
		}
		if (bank)
		{
			highlights = highlights.toBuilder().optionTarget(bankOptions()).build();
		}
	}

	/** On each item still to take, the withdraw option of the count left (Withdraw-5), else Withdraw-X: one click takes them all. */
	private MenuTarget withdrawOptions(SubStep withdraw)
	{
		List<MenuTarget> perItem = withdraw.getCarriedAfterBank().entrySet().stream()
			.filter(wanted -> wanted.getValue() > player.carried(wanted.getKey()))
			.map(wanted -> MenuTarget.builder().itemIds(Set.of(wanted.getKey()))
				.path(List.of(withdrawOption(wanted.getValue() - player.carried(wanted.getKey())))).build())
			.collect(toList());
		return MenuTarget.builder().alternatives(perItem).build();
	}

	/**
	 * How many of the item the current step wants carried once the bank closes, else what this bank visit asked for: one
	 * for a step that only names it.
	 */
	public int wantedAfterBank(int itemId)
	{
		SubStep step = getCurrent();
		Integer wanted = step == null ? null : step.getCarriedAfterBank().get(itemId);
		return wanted != null ? wanted : wantedThisVisit.getOrDefault(itemId, 1);
	}

	/** Whether this bank visit asked to withdraw the item, so its count stays once it is carried. */
	public boolean isWantedThisVisit(int itemId)
	{
		return !wantedThisVisit.isEmpty() && wantedThisVisit.containsKey(itemId);
	}

	/** How many of the item the current step still has to take from the bank. */
	public int stillToWithdraw(int itemId)
	{
		return Math.max(1, wantedAfterBank(itemId) - player.carried(itemId));
	}

	/** The bank lists the last X typed as its own "Withdraw-N" entry, so a count equal to it needs no typing. */
	private String withdrawOption(int count)
	{
		if (leftClicks.isFasterByClicking(count))
		{
			return "Withdraw-1";
		}
		boolean listed = BANK_COUNTS.contains(count) || count == client.getVarbitValue(VarbitID.BANK_REQUESTEDQUANTITY);
		return listed ? "Withdraw-" + count : "Withdraw-X";
	}

	/** The found booths' and bankers' "Bank", and "Use" on a bank chest that has no "Bank". */
	private MenuTarget bankOptions()
	{
		Set<Integer> chests = scene.getObjects().stream().filter(object -> !leftClicks.offers(object, StepHighlights.BANK_OPTION))
			.map(TileObject::getId).collect(toUnmodifiableSet());
		MenuTarget useOnChests = MenuTarget.builder().path(List.of(Acts.USE_OPTION)).objectIds(chests).build();
		return MenuTarget.builder().path(List.of(StepHighlights.BANK_OPTION))
			.objectIds(scene.getObjects().stream().map(TileObject::getId).collect(toUnmodifiableSet()))
			.npcIds(scene.getNpcs().stream().map(NPC::getId).collect(toUnmodifiableSet()))
			.alternatives(List.of(useOnChests)).build();
	}

	/**
	 * The act after the walk to the clue when it is on an object, outlined, filled and its option coloured from afar as the
	 * act would; on core's own object (a crate searched) only its option is coloured, as core outlines it. Listed right
	 * after the walk, not {@link #getNext}: that skips an act reading as the walk does ("Search the crate").
	 */
	private SubStep objectActAfterWalk(SubStep current)
	{
		SubStep next = withClueTileObject(listedAt(index + 1));
		boolean act = current != null && current.getKind() == Kind.WALK_TO_CLUE && next != null && next.getKind() == Kind.ACT
			&& !next.getObjectIds().isEmpty();
		return act ? next : null;
	}

	/**
	 * A search act on what stands on the clue's tile now, when that is another form than core marks (a wardrobe opened)
	 * or core knows the place alone (Ardougne's drawers): outlined by us then. Core's own form keeps core's ids.
	 */
	private SubStep withClueTileObject(SubStep act)
	{
		if (!isSearchAct(act) || routeStep == null)
		{
			return act;
		}
		Set<Integer> onTile = clueTileObjects().stream().map(TileObject::getId).collect(toUnmodifiableSet());
		boolean coresForm = onTile.stream().anyMatch(routeStep.getObjectIds()::contains);
		return onTile.isEmpty() || coresForm ? act : act.toBuilder().objectIds(onTile).build();
	}

	/** The objects on the clue's tiles that are searched, or opened to be searched. */
	private List<TileObject> clueTileObjects()
	{
		return routeStep.getTargets().stream().flatMap(tile -> sceneObjects.on(tile).stream())
			.filter(object -> leftClicks.offers(object, StepHighlights.SEARCH_OPTION) || leftClicks.offers(object, StepHighlights.OPEN_OPTION))
			.collect(toUnmodifiableList());
	}

	private static boolean isSearchAct(SubStep act)
	{
		return act != null && act.getKind() == Kind.ACT && StepHighlights.SEARCH_OPTION.equals(act.getOption());
	}

	/** A closed wardrobe or chest is opened before it is searched: its Open is marked until it shows Search. */
	private static List<String> optionPath(SubStep act)
	{
		if (act == null || act.getOption() == null)
		{
			return List.of();
		}
		return isSearchAct(act) ? List.of(StepHighlights.OPEN_OPTION, act.getOption()) : List.of(act.getOption());
	}

	/** An act on the clue's own object (the spirit tree), which core marks already: only its option is coloured. */
	private boolean isCoresOwnObject(SubStep current)
	{
		return current != null && current.getKind() == Kind.ACT && !current.getObjectIds().isEmpty()
			&& routeStep != null && routeStep.getObjectIds().containsAll(current.getObjectIds());
	}

	/**
	 * What the scene is searched for: the sub-step's own NPCs or objects with its option, the furniture a walk leads to,
	 * the STASH unit the next act searches, else the menu target's objects. {@code ahead}: the object act after the walk to
	 * the clue, on an object core doesn't mark (Juna, which core takes for an NPC); null for none.
	 */
	private MenuTarget outlineTarget(SubStep current, SubStep ahead, List<String> option)
	{
		MenuTarget.MenuTargetBuilder withOption = MenuTarget.builder().path(option);
		if (current != null && !current.getNpcIds().isEmpty())
		{
			return withOption.npcIds(current.getNpcIds()).build();
		}
		if (current != null && !current.getObjectIds().isEmpty())
		{
			return withOption.objectIds(current.getObjectIds()).build();
		}
		if (current != null && current.getWayIn() != null && !current.getWayIn().getUse().isEmpty())
		{
			return withOption.objectIds(Set.of(current.getWayIn().getObject())).build();
		}
		if (current != null && !current.getNpcNames().isEmpty())
		{
			return withOption.npcNames(current.getNpcNames()).build();
		}
		if (isApproach())
		{
			return rowTargets.located(getNext().getRow());
		}
		if (ahead != null)
		{
			return withOption.objectIds(ahead.getObjectIds()).build();
		}
		int stash = stashAhead();
		return stash != StepRequirements.NO_STASH ? MenuTarget.builder().objectIds(Set.of(stash)).build() : highlights.getMenuTarget();
	}

	/** The objects and NPCs found now, with the ones a left click uses filled. */
	private SceneHighlights searchScene(SubStep current, MenuTarget target, boolean bank, int tick)
	{
		List<TileObject> found = objectsFor(current, target, bank);
		boolean depleted = !bank && found.isEmpty() && MINE_OPTION.equals(current.getOption()) && !current.getObjectIds().isEmpty();
		if (depleted)
		{
			found = nearestDepletedRock(current.getGoal());
		}
		List<NPC> npcs = bank ? bankerIfNearer(current.getWaypoint(), found) : npcsFor(target);
		List<TileObject> objects = bank && !npcs.isEmpty() ? List.of() : found;
		String npcOption = bank || target.getPath().isEmpty() ? null : target.getPath().get(0);
		return withFills(SceneHighlights.builder().foundTick(tick)
			.emptySearches(scene.getFoundTick() == ActWatcher.NEVER ? 0 : scene.getEmptySearches() + 1)
			.objects(objects).npcs(npcs).bank(bank).npcOption(npcOption).depleted(depleted).build());
	}

	/**
	 * Where ore comes back: the depleted rock nearest the player, as the crow flies, around the walk's goal; around the
	 * player at the act, which has no tile of its own once at the step.
	 */
	private List<TileObject> nearestDepletedRock(WorldPoint goal)
	{
		Player self = client.getLocalPlayer();
		if (self == null)
		{
			return List.of();
		}
		WorldPoint at = self.getWorldLocation();
		WorldPoint around = goal != null ? goal : at;
		return sceneObjects.find(DEPLETED_ROCKS).stream().filter(rock -> rock.getWorldLocation().distanceTo(around) <= DEPLETED_ROCK_TILES)
			.min(Comparator.comparingInt(rock -> squaredDistance(rock.getWorldLocation(), at))).map(List::of).orElse(List.of());
	}

	private static int squaredDistance(WorldPoint a, WorldPoint b)
	{
		int dx = a.getX() - b.getX();
		int dy = a.getY() - b.getY();
		return dx * dx + dy * dy;
	}

	/** The banker nearest the player, where one is nearer than every booth or chest: the bank is opened at what is nearest. */
	private List<NPC> bankerIfNearer(WorldPoint bank, List<TileObject> booths)
	{
		Player self = client.getLocalPlayer();
		if (self == null)
		{
			return List.of();
		}
		WorldPoint at = self.getWorldLocation();
		int nearestBooth = booths.stream().mapToInt(booth -> booth.getWorldLocation().distanceTo2D(at)).min().orElse(Integer.MAX_VALUE);
		return sceneObjects.bankersNear(bank, BANK_TILES).stream()
			.filter(banker -> banker.getWorldLocation().distanceTo2D(at) < nearestBooth)
			.min(Comparator.comparingInt(banker -> banker.getWorldLocation().distanceTo2D(at)))
			.map(List::of).orElse(List.of());
	}

	private List<TileObject> objectsFor(SubStep current, MenuTarget target, boolean bank)
	{
		if (bank)
		{
			return sceneObjects.banksNear(current.getWaypoint(), BANK_TILES);
		}
		if (target.getObjectIds().stream().anyMatch(AbyssObstacles::isObstacle))
		{
			return abyssObstacle();
		}
		List<TileObject> objects = sceneObjects.find(target.getObjectIds());
		objects = offeringOption(objects, current.getOption());
		objects = onClueTiles(target, objects);
		objects = atExit(current, objects);
		return whereTaskBegan(objects);
	}

	/** A search outlines the object on the clue's tile, not every drawers of its id in town. */
	private List<TileObject> onClueTiles(MenuTarget target, List<TileObject> objects)
	{
		if (routeStep == null || !target.getPath().contains(StepHighlights.SEARCH_OPTION))
		{
			return objects;
		}
		List<TileObject> there = objects.stream().filter(object -> routeStep.getTargets().contains(object.getWorldLocation()))
			.collect(toUnmodifiableList());
		return there.isEmpty() ? objects : there;
	}

	/** The found objects and NPCs whose left click does what the step needs: at a bank stop, opens the bank. */
	private SceneHighlights withFills(SceneHighlights found)
	{
		if (found.isBank())
		{
			return found.toBuilder().fillObjects(stepHighlights.fillBanks(found.getObjects()))
				.fillNpcs(stepHighlights.fillBankers(found.getNpcs())).build();
		}
		return found.toBuilder().fillObjects(stepHighlights.fillObjects(found.getObjects(), highlights))
			.fillNpcs(stepHighlights.fillNpcs(found.getNpcs(), found.getNpcOption())).build();
	}

	/** The Abyss's outer ring is crossed by the obstacle the path line leads to, not the one spot the walk data names. */
	private List<TileObject> abyssObstacle()
	{
		TileObject obstacle = abyssObstacles.choose();
		return obstacle == null ? List.of() : List.of(obstacle);
	}

	/**
	 * An exit's own object, not another of the same id (the Mos Le'Harmless cave's two staircases): the one by the tile
	 * the exit is taken from, or all of them when none stands there. None while the ground around that tile is not all
	 * loaded: another of the id in view (Prifddinas's west gate, landing far from the south one, whose gate stands just
	 * past the scene's edge) would lead the line out the wrong way.
	 */
	private List<TileObject> atExit(SubStep current, List<TileObject> objects)
	{
		WorldPoint from = current != null && current.getKind() == Kind.EXIT ? current.getExit().getOrigin() : null;
		if (from == null)
		{
			return objects;
		}
		List<TileObject> near = objects.stream()
			.filter(object -> object.getWorldLocation().distanceTo(from) <= EXIT_OBJECT_TILES).collect(toUnmodifiableList());
		return !near.isEmpty() ? near : isLoadedAround(from) ? objects : List.of();
	}

	private boolean isLoadedAround(WorldPoint tile)
	{
		WorldView view = client.getTopLevelWorldView();
		return view.contains(tile.dx(-EXIT_OBJECT_TILES).dy(-EXIT_OBJECT_TILES)) && view.contains(tile.dx(EXIT_OBJECT_TILES).dy(EXIT_OBJECT_TILES));
	}

	private List<TileObject> offeringOption(List<TileObject> objects, String option)
	{
		return option == null ? objects
			: objects.stream().filter(object -> !leftClicks.isShownWithout(object, option)).collect(toUnmodifiableList());
	}

	/**
	 * An act's NPC given by name (Fycie) is found by name; the overlay leaves it to core while core marks it. Shortest
	 * Path names one NPC per ride (a charter's Trader Crewmember), but a port's crew have several ids: when the named one
	 * isn't there, an NPC of the same name near the boarding tile with the ride's option is it, else any NPC there with
	 * that option (a boat's ride may be another NPC's than the one the row names), unless a ride the player can't take
	 * names it. An exit through an NPC takes only one of the same name: a Vyrewatch still in flight leaves only
	 * Meiyerditch's other NPCs offering Talk-to.
	 */
	private List<NPC> npcsFor(MenuTarget target)
	{
		if (target.getNpcIds().isEmpty() && !target.getNpcNames().isEmpty())
		{
			return sceneObjects.npcsNamed(target.getNpcNames());
		}
		List<NPC> named = sceneObjects.npcs(target.getNpcIds());
		WorldPoint boarding = isApproach() ? getNext().getWaypoint() : getCurrent().getWaypoint();
		// A way in names the one NPC that lets the player in, of two alike at Awowogei's door: no stand-in by name
		if (!named.isEmpty() || target.getNpcIds().isEmpty() || target.getPath().isEmpty() || boarding == null
			|| getCurrent().getWayIn() != null)
		{
			return named;
		}
		String name = client.getNpcDefinition(target.getNpcIds().iterator().next()).getName();
		List<NPC> offering = sceneObjects.npcsNear(boarding, RIDE_NPC_TILES, target.getPath().get(0)).stream()
			.filter(npc -> !rowTargets.isLockedRideNpc(npc.getId())).collect(toUnmodifiableList());
		List<NPC> sameName = offering.stream().filter(npc -> SceneObjects.isNamed(npc, Collections.singleton(name))).collect(toUnmodifiableList());
		return sameName.isEmpty() && !isExit() ? offering : sameName;
	}

	/**
	 * A ride's crew found by name rather than id stand in for its named NPC in its menu too: their ids join the target's.
	 * A target that names its NPC only by name (Fycie) keeps its own option target instead.
	 */
	private void addCrewToMenuTarget(MenuTarget target, List<NPC> npcs)
	{
		MenuTarget menuTarget = highlights.getMenuTarget();
		Set<Integer> ids = new HashSet<>(target.getNpcIds());
		npcs.forEach(npc -> ids.add(npc.getId()));
		if (!target.getNpcIds().isEmpty() && ids.size() > target.getNpcIds().size() && menuTarget.getNpcIds().equals(target.getNpcIds()))
		{
			highlights = highlights.toBuilder().menuTarget(menuTarget.toBuilder().npcIds(Set.copyOf(ids)).build()).build();
		}
	}

	/**
	 * A plan searched from outside the way in, published once the player is through it: its route's first leg starts
	 * outside. The plan from inside follows.
	 */
	private boolean isPlannedBeforeGoingIn(Step step, Route committed)
	{
		WorldPoint at = player.getPosition().getTile();
		WorldPoint plannedFrom = committed == null || committed.getLegs().isEmpty() ? null : committed.getLegs().get(0).getFrom();
		return plannedFrom != null && at != null && isInsideWayIn(step, at) && !isInsideWayIn(step, plannedFrom);
	}

	private static StepIndex.WayIn wayInOf(Step step)
	{
		return step == null ? null : step.getData().getWayIn();
	}

	/** A way in entered at one of several places leads to the one the player used last (the crypt with the tunnel). */
	private List<SubStep> withRememberedWayIn(List<SubStep> listed, Step step)
	{
		StepIndex.WayIn way = wayInOf(step);
		WayInMemory.Entered entered = wayInMemory.enteredBy(way);
		if (entered == null)
		{
			return way == null || way.getTried().isEmpty() ? listed : withWayInTried(listed, way);
		}
		WorldPoint at = entered.getFrom();
		return listed.stream().map(sub -> sub.getWayIn() == way && (sub.getKind() == Kind.ENTER || sub.getKind() == Kind.WALK)
			? toRememberedPlace(sub, way, at) : sub)
			.collect(toUnmodifiableList());
	}

	/** The walk to, and the dig into, the mound the player went in by last: its tile marked, the spade used on it. */
	private static SubStep toRememberedPlace(SubStep sub, StepIndex.WayIn way, WorldPoint at)
	{
		SubStep.SubStepBuilder led = sub.toBuilder().text(way.getRememberedAct()).waypoint(at).goal(sub.getGoal() == null ? null : at);
		return (sub.getKind() == Kind.ENTER ? led.actItems(Set.of(ItemID.SPADE)).actOption(Acts.DIG_OPTION) : led).build();
	}

	/** Not known yet where the way leads in: its objects are each tried (a sarcophagus searched in each crypt). */
	private static List<SubStep> withWayInTried(List<SubStep> listed, StepIndex.WayIn way)
	{
		return listed.stream().map(sub -> sub.getWayIn() == way && sub.getKind() == Kind.ENTER
			? sub.toBuilder().objectIds(Set.copyOf(way.getTried())).option(way.getOption()).build() : sub)
			.collect(toUnmodifiableList());
	}

	private static boolean isInsideWayIn(Step step, WorldPoint at)
	{
		StepIndex.WayIn way = wayInOf(step);
		return way != null && way.isInside(at);
	}

	/** Going in (or already in): the rest of the way, then the clue's own sub-steps. */
	private List<SubStep> inWayIn(Step step, SubStep goIn)
	{
		List<SubStep> rest = new ArrayList<>();
		if (goIn != null)
		{
			rest.add(goIn);
		}
		if (!step.getTargets().isEmpty())
		{
			rest.add(LegSteps.walkToClue(step.getTargets().get(0), SubSteps.ARRIVE_TILES, StepIndex.Entry.NONE));
		}
		rest.addAll(subSteps.acts(step));
		return subSteps.withWayInEquipped(rest, step.getData());
	}

	/** Part way up a way in (the pyramid's lower levels), the step points on, not back to its ground-floor start. */
	private boolean partWayIn(WorldPoint tile)
	{
		SubStep current = getCurrent();
		StepIndex.WayIn way = current != null && current.getKind() == Kind.ENTER && current.getWayIn().isPartWay(tile)
			? current.getWayIn() : null;
		StepIndex.PickUp pickUp = way == null ? null : way.getPickUp();
		if (pickUp != null)
		{
			return pickUpOnTheWay(current, pickUp);
		}
		if (way == null)
		{
			return false;
		}
		WorldPoint to = way.getTo();
		boolean toNearby = !way.isNoLine() && PositionRules.near(to, tile, PART_WAY_LINE_TILES);
		StepIndex.WrongPlace wrong = way.getWrongPlace();
		if (wrong != null && wayInMemory.isInWrongPlace(way))
		{
			return replaceCurrent(current.toBuilder().text(wrong.getAct()).waypoint(null).objectIds(Set.copyOf(wrong.getObjects()))
				.option(wrong.getOption()).actItems(Set.of()).actOption(null).build());
		}
		SubStep.SubStepBuilder partWay = current.toBuilder().text(way.getPartWayLine()).waypoint(toNearby ? to : null);
		// Inside a crypt: its sarcophagus, searched for the tunnel, in place of the remembered mound's dig
		return replaceCurrent(way.getTried().isEmpty() ? partWay.build()
			: partWay.objectIds(Set.copyOf(way.getTried())).option(way.getOption()).actItems(Set.of()).actOption(null).build());
	}

	/**
	 * Part way in, the ground items to pick up first (the Mogre Camp's rocks): to the tile one always lies on until the
	 * first is picked up, each outlined where it lies, then on through the way.
	 */
	private boolean pickUpOnTheWay(SubStep current, StepIndex.PickUp pickUp)
	{
		int counted = pickUp.getVarbit() < 0 ? 0 : client.getVarbitValue(pickUp.getVarbit());
		int carried = Math.min(pickUp.getCount(), Math.max(counted, carriedCount(pickUp.getId())));
		boolean done = carried >= pickUp.getCount();
		pickUpTiles = done ? List.of() : sceneObjects.groundItemTiles(pickUp.getId());
		return replaceCurrent(current.toBuilder()
			.text(done ? KEEP_GOING + pickUp.getThen() : "Pick up " + pickUp.getCount() + " " + pickUp.getName() + " (" + carried + "/" + pickUp.getCount() + ")")
			.detail(null).groundItem(done ? -1 : pickUp.getId()).waypoint(done ? current.getWayIn().getTo() : carried == 0 ? pickUp.getTile() : null).build());
	}

	/**
	 * A kill for a key or an item, once it lies on the ground: picked up before anything else, not another kill (the
	 * mangled bones by the barbarian just killed).
	 */
	private boolean dropToPickUp()
	{
		SubStep current = getCurrent();
		if (current != null && current.equals(dropPickUp) && sceneObjects.groundItemTiles(current.getGroundItem()).isEmpty())
		{
			return replaceCurrent(beforePickUp);
		}
		Stage stage = current == null || current.getGroundItem() >= 0 ? null
			: current.getKind() == Kind.ACT ? current.getStage() : SubSteps.isWalk(current) && leadsToKillForItem() ? listedAt(index + 1).getStage() : null;
		if (stage == null || stage.getKind() != Stage.Kind.KEY)
		{
			return false;
		}
		int dropped = stage.getItemIds().stream().filter(id -> !sceneObjects.groundItemTiles(id).isEmpty()).findFirst().orElse(-1);
		if (dropped < 0)
		{
			return false;
		}
		String name = stage.getItemName() != null ? stage.getItemName() : client.getItemDefinition(dropped).getName();
		beforePickUp = current;
		dropPickUp = SubStep.of(Kind.ACT, "Pick up the " + name.toLowerCase(Locale.ROOT)).groundItem(dropped)
			.heldWhenDone(Set.copyOf(stage.getItemIds())).done(SubStep.Done.ITEM_HELD).build();
		return replaceCurrent(dropPickUp);
	}

	/** An act's ground item (king worms): outlined where it lies, the nearest as the waypoint. */
	private boolean pickUpForAct(WorldPoint tile)
	{
		SubStep current = getCurrent();
		if (current == null || current.getKind() != Kind.ACT || current.getGroundItem() < 0)
		{
			return false;
		}
		WorldPoint only = current.getGroundItemTile();
		pickUpTiles = sceneObjects.groundItemTiles(current.getGroundItem()).stream().filter(at -> only == null || only.equals(at))
			.collect(toUnmodifiableList());
		WorldPoint nearest = nearest(tile);
		return replaceCurrent(current.toBuilder().waypoint(nearest != null ? nearest : only).build());
	}

	/** The pick-up tile nearest the player; null with no tile or none to pick up. */
	private WorldPoint nearest(WorldPoint tile)
	{
		return tile == null ? null : pickUpTiles.stream().min(Comparator.comparingInt(at -> at.distanceTo2D(tile))).orElse(null);
	}

	private int carriedCount(int itemId)
	{
		return player.now().count(Container.INVENTORY, itemId);
	}

	/**
	 * A destination list's key for a row with no key of its own (a minecart's station, a boat's number) is known only once
	 * the list is open: the step's text names it from then on.
	 */
	private boolean keyFromOpenList()
	{
		SubStep current = getCurrent();
		CatalogRow row = current == null ? null : current.getRow();
		String key = row == null || row.getKey() != null || row.getPick() == null ? null
			: row.getLine() == MenuLine.BOAT ? menuLines.boatKey(highlights.getMenuTarget().getLineName()) : listKey(row);
		return key != null && !current.getText().contains(MenuLines.keyText(key))
			&& replaceCurrent(current.toBuilder().text(LegSteps.travelLine(row, key)).build());
	}

	private String listKey(CatalogRow row)
	{
		int line = menuLines.listIndex(row.getPick());
		return line < 0 || line >= MenuLines.HOTKEYS.length() ? null : String.valueOf(MenuLines.HOTKEYS.charAt(line));
	}

	/** The current step's obelisk is lit: what is left is the wait on its platform. */
	public boolean isObeliskActivated()
	{
		return obelisk.isLit();
	}

	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOADING || event.getGameState() == GameState.HOPPING)
		{
			scene = SceneHighlights.NONE;
		}
		else if (event.getGameState() == GameState.LOGGED_IN)
		{
			scene = scene.toBuilder().foundTick(ActWatcher.NEVER).build();
			refreshObjects();
		}
	}

	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		SubStep current = getCurrent();
		travel.onMenuOptionClicked(event, current, highlights.getMenuTarget());
		// The object is often clicked from afar, during the walk to it: the click counts whatever the sub-step.
		if (isObjectClick(event) && isTaskObject(event.getId()))
		{
			taskStartedKey = routeStep.getKey();
			WorldView view = client.getTopLevelWorldView();
			taskStartedAt = view == null ? null : WorldPoint.fromScene(view, event.getParam0(), event.getParam1(), view.getPlane());
		}
		else if (isTaskCastItem(event.getItemId()) || usesTaskItem(current, event.getItemId()))
		{
			taskStartedKey = routeStep.getKey();
			taskStartedAt = player.getPosition().getTile();
		}
	}

	/** Lines that show a way in shut, or may mean the game refused the current teleport or book change. */
	public void onChatMessage(ChatMessage message)
	{
		SubStep current = getCurrent();
		boolean gameLine = message.getType() == ChatMessageType.GAMEMESSAGE || message.getType() == ChatMessageType.MESBOX;
		if (gameLine)
		{
			wayInMemory.onGameLine(wayInOf(routeStep), message.getMessage());
		}
		travel.onChatMessage(message, current);
	}

	private void follow(Route committed)
	{
		Step step = routes.travelStep();
		WorldPoint tile = player.getPosition().getTile();
		noteDeposit(routeStep, step);
		route = committed;
		beginStep(step);
		boolean atStep = step != null && !itemsFirst(committed, step) && (stillAtAct(step, tile) || arrived(step));
		List<SubStep> base = step == null || committed == null && !atStep ? List.of()
			: subSteps.withCreateLast(atStep ? actsHere(step, tile) : subSteps.of(committed, step), step);
		actsListed = atStep;
		steps = withRememberedWayIn(deposit.before(base, tile), step);
		index = 0;
		travel.reset();
		advance(tile);
		// A plan comes each tick while walking: the rewrites a tick makes are made again before anything is shown
		rewriteCurrent(tile);
		refreshOnActTile(tile);
		updateHighlights();
		// After the highlights: a boat's key is read for the dock they name
		keyFromOpenList();
		refreshObjects();
		notifyListeners();
	}

	/** A step's task and spent items start over with the step, even when an earlier clue had the same key. */
	private void beginStep(Step step)
	{
		if (routeStep == null || step == null || !routeStep.getKey().equals(step.getKey()))
		{
			stepSince = client.getTickCount();
			taskStartedKey = null;
			taskStartedAt = null;
			spentStepKey = null;
		}
		routeStep = step;
	}

	static boolean isObjectClick(MenuOptionClicked event)
	{
		return LeftClicks.OBJECT_OPTIONS.contains(event.getMenuAction()) || event.getMenuAction() == MenuAction.WIDGET_TARGET_ON_GAME_OBJECT;
	}

	/**
	 * While an enemy fights the player, the step's fighting act is shown whatever line is current: gear swapped to fight
	 * makes a new plan, whose lines start again at putting the step's gear on, which waits until the enemy is dead.
	 */
	private boolean refreshFight()
	{
		NPC enemy = actWatcher.getEnemy();
		SubStep act = enemy == null ? listedAt(index)
			: steps.stream().skip(index).filter(SubStep::isFights).findFirst().orElse(listedAt(index));
		SubStep view = null;
		SubStep again = null;
		if (act != null && act.isFights())
		{
			if (enemy != null)
			{
				view = SubStep.of(Kind.ACT, "Kill the " + (enemy.getName() == null ? "enemy" : enemy.getName()))
					.npcIds(Set.of(enemy.getId())).option(ATTACK).build();
				again = act.toBuilder().text(act.getAgain()).build();
			}
			else if (actWatcher.foughtSince(stepSince))
			{
				view = act.toBuilder().text(act.getAgain()).build();
			}
		}
		Fight next = view == null ? null : new Fight(view, again);
		boolean changed = !Objects.equals(next, fight);
		fight = next;
		return changed;
	}

	/** An act used only on its own tile (a drop, a feel) has its items highlighted the tick the player steps onto it. */
	private boolean refreshOnActTile(WorldPoint tile)
	{
		SubStep current = getCurrent();
		boolean on = current != null && current.getWaypoint() != null && current.getWaypoint().equals(tile);
		boolean changed = on != onActTile;
		onActTile = on;
		return changed;
	}

	private void noteDeposit(Step ended, Step next)
	{
		boolean emote = ended != null && ClueTypes.EMOTE.equals(ended.getType()) && ended.getData().getStash() != null;
		if (!emote || next != null && ended.getKey().equals(next.getKey()))
		{
			return;
		}
		StashMemory.State stash = stepNeeds.of(ended).getStash();
		List<String> back = itemsToPutBack(ended);
		if (stash == StashMemory.State.EMPTY && !back.isEmpty())
		{
			int stashId = ended.getRequirements().getStashObjectId();
			deposit.start(ended.getData().getStash().getTile(), stashId, back);
		}
	}

	/** The ended emote's items still on the player, by the names of the ones carried; none once all are put back. */
	private List<String> itemsToPutBack(Step ended)
	{
		Set<Integer> carried = player.carriedIds();
		return ended.getRequirements().getItems().stream()
			.flatMap(need -> GearActs.meetingNeed(need, carried).stream())
			.map(id -> client.getItemDefinition(id).getName())
			.collect(toUnmodifiableList());
	}

	/** The box's left click is the place last taken from it, until a hover shows otherwise. */
	private void noteBoxUsed(SubStep done)
	{
		MenuTarget target = highlights.getMenuTarget();
		if (done.getKind() == Kind.TELEPORT && target.getLine() == MenuLine.BOX)
		{
			leftClicks.learnBoxUsed(target.getObjectIds(), target.destination());
		}
	}

	private void noteRingHop(SubStep done, WorldPoint landing)
	{
		if (done.getKind() == Kind.FAIRY_RING)
		{
			chainLanding = done.getGoal() == null ? landing : null;
		}
	}

	/**
	 * Part way through a chained fairy code, by the ring it landed at: a plan made here would start the chain over, so
	 * none is made until the last code is dialled, the player walks off or the clue moves on to another step.
	 */
	private boolean isMidChain()
	{
		WorldPoint at = player.getPosition().getTile();
		Step clueStep = routes.travelStep();
		boolean sameStep = clueStep != null && routeStep != null && clueStep.getKey().equals(routeStep.getKey());
		return chainLanding != null && sameStep && TravelWatcher.isRingStep(getCurrent()) && at != null && at.distanceTo2D(chainLanding) <= CHAIN_RING_TILES;
	}

	private boolean advance(WorldPoint tile)
	{
		boolean moved = false;
		while (index < steps.size() && isComplete(steps.get(index), tile))
		{
			noteRingHop(steps.get(index), tile);
			noteBoxUsed(steps.get(index));
			noteItemsSpent(steps.get(index));
			index++;
			travel.reset();
			moved = true;
		}
		SubStep current = listedAt(index);
		if (isStepAct(current) && routeStep != null)
		{
			actReachedStepKey = actKey(routeStep);
		}
		return moved;
	}

	/** An act of the step itself: gear put on at the bank (a lumberjack outfit) is no sign of having reached the step. */
	private static boolean isStepAct(SubStep sub)
	{
		return sub != null && sub.getKind() == Kind.ACT && !sub.isPreparation();
	}

	private boolean stillAtAct(Step step, WorldPoint tile)
	{
		return actKey(step).equals(actReachedStepKey) && tile != null && step.getTargets().stream()
			.anyMatch(target -> target.distanceTo2D(tile) <= STAY_AT_ACT_TILES && !isAllGrowing(step, target));
	}

	/** A planting place whose every patch still grows a crop: the plan has left it for another, and so does the guide. */
	private boolean isAllGrowing(Step step, WorldPoint place)
	{
		return step.getData().isPlants() && player.now().getGrowingAllotments().contains(place);
	}

	/**
	 * Standing at the step isn't doing it while its item still has to come from the bank (Charlie's iron dagger), or is
	 * nowhere at all: the route's bank stop, or the box's list of what is missing, comes first.
	 */
	private boolean itemsFirst(Route committed, Step step)
	{
		if (committed != null)
		{
			return committed.isBanked();
		}
		Plan plan = routes.getPlan();
		return step.getKey().equals(plan.getStepKey()) && plan.getBest() == null && !plan.getRequirementNotes().isEmpty();
	}

	/**
	 * Arrived where the planner can't see it: the step's NPC is in the scene a short walk away (Brimstail inside his
	 * cave, where core's tile is the entrance), or the player is beside a cache tile of the step core doesn't give. A
	 * step of several places or a probe trip never arrives this way: their NPCs and tiles belong to one stage. Nor does
	 * the NPC that only drops a key: the step is done at the object the key opens.
	 */
	private boolean arrived(Step step)
	{
		PlanStart start = routes.getStart();
		WalkCosts walk = start == null ? null : start.getWalk();
		boolean parts = step.getStages().stream().allMatch(stage -> stage.getKind() == Stage.Kind.PART);
		if (walk == null || step.getWaypointAct() != null || !parts || ClueTypes.HOT_COLD.equals(step.getType()))
		{
			return false;
		}
		boolean besideOtherTile = step.getOtherTiles().stream().anyMatch(other -> walk.costNear(other) <= ARRIVED_WALK_TILES);
		return besideOtherTile || isNpcAShortWalkAway(step, walk);
	}

	private boolean isNpcAShortWalkAway(Step step, WalkCosts walk)
	{
		List<String> npcs = step.getNpcsAtStep();
		return !sceneObjects.npcs(npc -> SceneObjects.isNamed(npc, npcs) && walk.costNear(npc.getWorldLocation()) <= ARRIVED_WALK_TILES)
			.isEmpty();
	}

	private List<SubStep> actsHere(Step step, WorldPoint tile)
	{
		SubStep stageAct = actHere(step, tile);
		return stageAct.getStage() != null ? SubSteps.stageActs(stageAct.getStage()) : subSteps.acts(step);
	}

	/**
	 * At a step of several places, the act of the stage nearest to the player. A place on another floor counts as further
	 * off, not out of reach: a tree up a ladder is still nearer than an NPC across the map. A stage done anywhere (a
	 * prayer to activate) is here wherever the player is, and comes first, as the route lists it.
	 */
	private static SubStep actHere(Step step, WorldPoint tile)
	{
		Optional<Stage> anywhere = step.getStages().stream()
			.filter(stage -> stage.getKind() != Stage.Kind.FINAL && stage.getTiles().isEmpty()).findFirst();
		if (anywhere.isPresent())
		{
			return SubSteps.stageAct(anywhere.get());
		}
		Stage nearest = null;
		int nearestDistance = Integer.MAX_VALUE;
		for (Stage stage : step.getStages())
		{
			for (WorldPoint at : stage.getTiles())
			{
				int floors = tile == null ? 0 : Math.abs(at.getPlane() - tile.getPlane());
				int distance = tile == null ? Integer.MAX_VALUE - 1 : at.distanceTo2D(tile) + floors * OTHER_FLOOR_TILES;
				if (distance < nearestDistance)
				{
					nearest = stage;
					nearestDistance = distance;
				}
			}
		}
		return nearest == null || nearest.getKind() == Stage.Kind.FINAL ? Acts.act(step) : SubSteps.stageAct(nearest);
	}

	/** Each probe tile of a hot/cold step, and each stage left of a step of several places, is an act of its own. */
	private static String actKey(Step step)
	{
		return step.getKey() + "@" + step.getTargets();
	}

	/** An ended emote's STASH items are still carried, so the guide walks back to its unit to put them away. */
	public boolean owesStashPutBack()
	{
		return deposit.getAt() != null;
	}

	/** The box shows the acts alone: nothing to travel. */
	public boolean isAtStep()
	{
		return !steps.isEmpty() && steps.stream().allMatch(sub -> sub.getKind() == Kind.ACT);
	}

	private void clear()
	{
		route = null;
		routeStep = null;
		stepSince = ActWatcher.NEVER;
		taskStartedKey = null;
		taskStartedAt = null;
		spentStepKey = null;
		jumpedFrom = null;
		actReachedStepKey = null;
		chainLanding = null;
		steps = List.of();
		index = 0;
		travel.clear();
		lastTile = null;
		actsListed = false;
		waiting = null;
		fight = null;
		boxView = null;
		pickUpTiles = List.of();
		deposit.clear();
		obelisk.clear();
		highlights = Highlights.NONE;
		scene = SceneHighlights.NONE;
	}

	/** A teleport or book change is under way, until the player lands: its item, spell and tab are already used. */
	public boolean isTravelling()
	{
		return travel.isTravelling();
	}

	/**
	 * A walk to NPCs ends once one of them is close by, not only at the planned tile. Any of the clue's own targets will do
	 * (waterfiends across the Ancient Cavern from the listed spawn); on a walk to a stage, one of the same kind elsewhere on
	 * the way (a werewolf before the skullball trapdoor) doesn't end it unless it is also by the walk's goal.
	 */
	private boolean stageNpcNearby(SubStep step, WorldPoint tile)
	{
		WorldPoint goal = step.getKind() == Kind.WALK_TO_CLUE || leadsToKillForItem() ? null : step.getGoal();
		return !step.getNpcIds().isEmpty() && tile != null && scene.getNpcs().stream()
			.map(NPC::getWorldLocation)
			.anyMatch(at -> PositionRules.near(at, tile, SubSteps.AREA_ARRIVE_TILES)
				&& (goal == null || at.distanceTo2D(goal) <= SubSteps.AREA_ARRIVE_TILES));
	}

	/** The walk leads to a kill for a key or an item: any of its NPCs close by will do, wherever the planned spot is. */
	private boolean leadsToKillForItem()
	{
		SubStep next = listedAt(index + 1);
		return next != null && next.getStage() != null && next.getStage().getKind() == Stage.Kind.KEY;
	}

	/**
	 * A walk to objects each player sees differently (Dorgesh-Kaan's broken lamps) ends once one offering the act is in the
	 * scene: the planned tile is any of them, and the act's line leads to the nearest.
	 */
	private boolean perPlayerObjectInSight(SubStep step)
	{
		return step.getOption() != null && !step.getObjectIds().isEmpty() && scene.getObjects().stream().anyMatch(leftClicks::changesForm);
	}

	/** A walk to outlined objects ends beside one of them: an allotment patch is wider than the arrival radius. */
	private boolean besideStageObject(SubStep step, WorldPoint tile)
	{
		WorldView view = client.getTopLevelWorldView();
		return !step.getObjectIds().isEmpty() && tile != null && view != null
			&& scene.getObjects().stream().anyMatch(object -> tilesFromFootprint(view, object, tile) <= 1);
	}

	private static int tilesFromFootprint(WorldView view, TileObject object, WorldPoint tile)
	{
		if (!(object instanceof GameObject))
		{
			return object.getWorldLocation().distanceTo(tile);
		}
		GameObject game = (GameObject) object;
		Point min = game.getSceneMinLocation();
		WorldPoint southWest = WorldPoint.fromScene(view, min.getX(), min.getY(), game.getPlane());
		return new WorldArea(southWest, game.sizeX(), game.sizeY()).distanceTo(tile);
	}

	private boolean isComplete(SubStep step, WorldPoint tile)
	{
		switch (step.getKind())
		{
			case WALK:
			case WALK_TO_CLUE:
				return isWalkDone(step, tile);
			case WILDERNESS_EXIT:
				return tile != null && tile.getY() <= step.getGoal().getY();
			case FAIRY_RING:
				// A chained code's earlier rings land where no row says, or nowhere (DJQ): any landing, or the player
				// back after vanishing, ends them.
				return step.getGoal() == null ? travel.hasLeftByRing() : travel.hasLanded(step, tile);
			case TELEPORT:
			case EXIT:
				return travel.hasLanded(step, tile);
			case ENTER:
				return step.getWayIn().isInside(tile);
			case SPELLBOOK_SWAP:
			case CHANGE_BOOK:
				return Book.of(client.getVarbitValue(VarbitID.SPELLBOOK)) == step.getBook();
			case BANK:
				return bankMemory.isBankOpen();
			case WITHDRAW:
				// Closed without all its items, the bank is the step until the plan sends the player back to it
				return !bankMemory.isBankOpen() && player.carriedIds().containsAll(step.getBankItems())
					&& step.getCarriedAfterBank().entrySet().stream().allMatch(item -> player.carried(item.getKey()) >= item.getValue());
			case ACT:
				return isActDone(step);
			default:
				throw new IllegalArgumentException("unhandled sub-step kind " + step.getKind());
		}
	}

	private boolean isWalkDone(SubStep walk, WorldPoint tile)
	{
		return walk.getDone() == SubStep.Done.STASH_DEPOSITED && deposit.getAt() == null || PositionRules.near(tile, walk.getGoal(), walk.getRadius())
			|| walk.getSpans().stream().anyMatch(place -> place.spans(tile)) || stageNpcNearby(walk, tile)
			|| perPlayerObjectInSight(walk) || besideStageObject(walk, tile);
	}

	private boolean isActDone(SubStep act)
	{
		switch (act.getDone())
		{
			case WORN:
			case SLOTS_EMPTY:
				return gearActs.isDone(act, routeStep);
			case STASH_DEPOSITED:
				return deposit.getAt() == null;
			case STASH_WITHDRAWN:
				return !subSteps.takeFromStash(routeStep);
			case ITEM_CARRIED:
				return player.carriesItemNamed(act.getCarriedWhenDone());
			case ITEM_GONE:
				return !player.holdsOrWearsItemNamed(act.getActItemNamed());
			case ITEMS_GONE:
				return act.getActItems().stream().noneMatch(player.carriedIds()::contains);
			case ITEM_HELD:
				return act.getHeldWhenDone().stream().anyMatch(player.carriedIds()::contains);
			case TRACK_PLAYING:
				return isPlaying(act.getTrack());
			case UNDER_WEIGHT:
				return player.now().getWeight() < routeStep.getData().getWayIn().getMaxWeight();
			default:
				return actWatcher.isDone(act.getDone(), stepSince);
		}
	}

	private boolean isPlaying(String track)
	{
		Widget nowPlaying = client.getWidget(InterfaceID.Music.NOW_PLAYING_TEXT);
		return nowPlaying != null && Text.removeTags(nowPlaying.getText()).trim().equalsIgnoreCase(track);
	}

	/**
	 * The scene is searched again for the new sub-step's objects and NPCs. The task's carried items are added at once: a
	 * plan arrives between ticks (after each item gained), and they would be missing until the next tick otherwise.
	 */
	private void updateHighlights()
	{
		scene = SceneHighlights.NONE;
		highlights = stepHighlights.refreshed(stepHighlights.of(getCurrent(), routeStep), getCurrent(), routeStep);
		int stash = stashAhead();
		if (stash != StepRequirements.NO_STASH)
		{
			highlights = StepHighlights.searchStash(highlights.toBuilder(), stash).build();
		}
	}

	/** Walking to the STASH unit the next act searches: it is outlined from the walk on, like a bank. */
	private int stashAhead()
	{
		SubStep current = getCurrent();
		SubStep next = listedAt(index + 1);
		return current != null && current.getKind() == Kind.WALK && next != null ? stepHighlights.stashOf(next, routeStep) : StepRequirements.NO_STASH;
	}

	private boolean refreshBox()
	{
		SubStep talk = boxTalk();
		String box = talk == null ? null : actWatcher.getBox();
		SubStep view = box == null ? null : Acts.boxView(talk, box, actWatcher.isBoxOpen(), actWatcher.isBoxSolved());
		boolean changed = !Objects.equals(view, boxView);
		boxView = view;
		return changed;
	}

	/** The talk to the step's NPC that hands over a box: the act now, or the talk before the act for the box it handed over. */
	private SubStep boxTalk()
	{
		SubStep act = listedAt(index);
		SubStep before = index > 0 ? listedAt(index - 1) : null;
		SubStep talk = before != null && before.getDone() == SubStep.Done.CHALLENGE_ITEM ? before : act;
		boolean isTalk = talk != null && talk.getKind() == Kind.ACT && talk.getActItemNamed() == null && routeStep != null
			&& talk.getText().startsWith(TALK_TO)
			&& routeStep.getNpcs().contains(talk.getText().substring(TALK_TO.length()));
		return isTalk ? talk : null;
	}

	/** A gear act listing what to put on or take off now. */
	private boolean refreshCurrent()
	{
		SubStep current = getCurrent();
		return current != null && replaceCurrent(gearActs.refresh(current, routeStep));
	}

	/** The current sub-step rewritten; the caller's tick updates the highlights once for every change. */
	private boolean replaceCurrent(SubStep listed)
	{
		if (listed.equals(getCurrent()))
		{
			return false;
		}
		List<SubStep> updated = new ArrayList<>(steps);
		updated.set(index, listed);
		steps = List.copyOf(updated);
		return true;
	}

	/**
	 * A task act shows what to do first, or the making step it is at, under the act, and nothing once neither applies (the
	 * staff wielded): task acts have no detail of their own.
	 */
	private boolean showMaking()
	{
		SubStep current = getCurrent();
		return current != null && current.isTask() && replaceCurrent(current.toBuilder().detail(taskActs.detail(routeStep)).build());
	}

	private void notifyListeners()
	{
		listeners.forEach(Runnable::run);
	}

	@Value
	private static class Waiting
	{
		Route route;
		/** Where the player stood when it came: a route from farther away than a step is stale. */
		WorldPoint from;
	}

	/** The fight shown while an enemy attacks, and the act to do again after it. */
	@Value
	private static class Fight
	{
		SubStep view;
		SubStep again;
	}

	/** The objects and NPCs found in the loaded scene for the current sub-step, searched again every few ticks. */
	@Value
	@Builder(toBuilder = true)
	private static class SceneHighlights
	{
		static final SceneHighlights NONE = SceneHighlights.builder().build();

		@Builder.Default
		List<TileObject> objects = List.of();
		@Builder.Default
		List<NPC> npcs = List.of();
		/** Outlined objects whose left click does what the step needs. */
		@Builder.Default
		List<TileObject> fillObjects = List.of();
		@Builder.Default
		List<NPC> fillNpcs = List.of();
		/** The bank booths, chests and bankers of a bank stop, filled when their left click opens the bank. */
		boolean bank;
		/** The option an outlined NPC is filled for when it is its left click (the Guardian mummy's Start-minigame). */
		String npcOption;
		/** No rock of a mining task has ore: the objects are its nearest depleted rock. */
		boolean depleted;
		/** The tick of the last search; {@link ActWatcher#NEVER} forces one. */
		@Builder.Default
		int foundTick = ActWatcher.NEVER;
		/**
		 * Searches since the last that found something: a house's furniture appears a tick or two after the load, so empty
		 * searches repeat every tick at first, then every few ticks.
		 */
		int emptySearches;

		boolean isEmpty()
		{
			return objects.isEmpty() && npcs.isEmpty();
		}
	}
}
