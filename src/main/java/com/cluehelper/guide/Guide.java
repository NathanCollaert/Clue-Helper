package com.cluehelper.guide;

import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.*;
import com.cluehelper.player.*;
import com.cluehelper.route.*;
import com.cluehelper.travel.*;
import com.google.common.base.Strings;
import java.math.*;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Function;
import java.util.stream.*;
import javax.inject.*;
import lombok.*;
import lombok.experimental.PackagePrivate;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.config.RuneScapeProfileType;
import net.runelite.client.eventbus.*;
import net.runelite.client.plugins.cluescrolls.ClueScrollService;

/**
 * Makes one list of the route's sub-steps and those of the step's program, and holds the first still to do. It is
 * worked out anew each tick, so what is undone comes back by itself.
 */
@Singleton
public class Guide
{
	private static final String WORDS_FILE = "box-words";
	private static final String NEEDS_IN_WORDS_FILE = "needs-in-words";
	private static final float AFTER_THE_ROUTE_IS_KNOWN = -4;
	/** Ends further apart than this are a jump, as stairs underground are: nobody is carried over the tiles between. */
	private static final int LONGEST_RIDE = 64;

	@Inject
	Client client;

	@Inject
	EventBus eventBus;

	@Inject
	ScheduledExecutorService executor;

	@Inject
	BakedFile bakedFile;

	@Inject
	PlayerReader playerReader;

	@Inject
	ClueInHand clueInHand;

	/** Knows a clue is held also where the baked steps, and so its step, could not be read. */
	@Inject
	ClueScrollService clueScrollService;

	@Inject
	Routes routes;

	@Inject
	Evaluator evaluator;

	@Inject
	TeleportMenuHotkeys hotkeys;

	@Inject
	Walks walks;

	/** By the name of a reason for no route or of a line of the guide's own. Empty until read. */
	volatile Map<String, Words> wordsByKey = Map.of();

	/** The words for a need that says nothing by itself, as one of a var. Empty until read. */
	@Getter
	volatile Map<Condition, NeedInWords> needsInWords = Map.of();

	/**
	 * How many of each item to withdraw the player is to end with. Kept from the bank's opening until it is closed and
	 * the route was worked out again: until then the route still asks for what was taken.
	 */
	final Map<Integer, Integer> wantedByItem = new LinkedHashMap<>();
	PlayerState beforeTheBank;
	Routes.Answer lastAnswerAtTheBank;

	/** Null where nothing is known to show. For the client thread, like every field but the words. */
	@Getter
	Shown shown;

	/** The clicked crossing that carries the player at this tick. Null for none. */
	@PackagePrivate
	Course.Crossing carriedOver;

	public void start()
	{
		executor.execute(() ->
		{
			needsInWords = bakedFile.load(NEEDS_IN_WORDS_FILE, NeedInWords.class).stream()
				.collect(Collectors.toMap(NeedInWords::getNeed, Function.identity()));
			wordsByKey = bakedFile.load(WORDS_FILE, Words.class).stream()
				.collect(Collectors.toMap(Words::getKey, Function.identity()));
			hotkeys.load();
		});
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
		shown = null;
	}

	@Subscribe(priority = AFTER_THE_ROUTE_IS_KNOWN)
	public void onWayAnswered(Routes.WayAnswered answered)
	{
		onGameTick(null);
	}

	@Subscribe(priority = AFTER_THE_ROUTE_IS_KNOWN)
	public void onGameTick(GameTick tick)
	{
		Optional<PlayerState> player = playerReader.state();
		boolean isOnASpecialWorld = RuneScapeProfileType.getCurrent(client) != RuneScapeProfileType.STANDARD;
		boolean hasNoClueToSayItFor = bakedFile.isBroken() && clueScrollService.getClue() == null;
		if (player.isEmpty() || isOnASpecialWorld || wordsByKey.isEmpty() || hasNoClueToSayItFor)
		{
			shown = null;
			return;
		}
		shown = bakedFile.isBroken() ? inWords(Line.DATA_NOT_LOADED, Stream.empty())
			: shownFor(clueInHand.steps().stream().findFirst().orElse(null), player.get(), routes.getAnswer());
	}

	/**
	 * Reads nothing but what it is given and what the bank asked for at the last ticks, so that a recording of the
	 * three can be played again.
	 *
	 * @param step null where no step is known
	 */
	Shown shownFor(Step step, PlayerState player, Routes.Answer answer)
	{
		rememberWhatIsWanted(player, answer);
		Route route = answer.getRoute();
		if (route == null)
		{
			return inWords(answer.getWhyNone(), Stream.of(answer.getLackedByTheWay(), answer.getLackedByTheStep()));
		}
		List<Entry> stillToDo = listOf(step, player, route).stream()
			.filter(entry -> isStillToDo(entry.getSubStep(), player))
			.collect(Collectors.toList());
		int wildernessLevel = routes.wildernessLevelOf(route);
		String danger = wildernessLevel == 0 ? null : lineOf(Line.WILDERNESS_LEVEL, wildernessLevel);
		Ahead ahead = aheadOn(route, player);
		Course.Crossing passed = crossingUnderWay(ahead, player.getTile());
		List<WorldPoint> walk = walkUnderWay(ahead, passed == null ? player.getTile() : passed.getTakenAt());
		if (passed != null && passed.equals(carriedOver))
		{
			// Where the map lets a player stand, a line from the near end would be led back from them to it.
			walk = walk.subList(1, walk.size());
		}
		return new Shown(stillToDo.isEmpty() ? null : stillToDo.get(0), danger, warningsAt(step, player), null,
			stillToDo.size() < 2 ? null : stillToDo.get(1).getSubStep(), crossingOn(walk, ahead, passed), moveIn(ahead), walk);
	}

	/** @param step null where no step is known */
	private List<String> warningsAt(Step step, PlayerState player)
	{
		return wordsByKey.values().stream()
			.filter(words -> step != null && step.getKey().equals(words.getStep()) && evaluator.holds(words.getOnlyWhen(), player))
			.flatMap(words -> words.getNotes().stream())
			.collect(Collectors.toList());
	}

	/** Every sub-step of the route the player has not behind them, those of the step's parts among them, and then the program's. */
	List<Entry> listOf(Step step, PlayerState player, Route route)
	{
		Stream<Entry> ofTheStep = step == null || step.getProgram() == null ? Stream.empty() : atThePlace(step, player);
		return Stream.concat(onTheRoute(route, step, player).stream(), ofTheStep)
			.collect(Collectors.toList());
	}

	/** The acts of a step that has them, with its gear before them but after an enemy that is there now and the walk into the step's area. */
	private Stream<Entry> atThePlace(Step step, PlayerState player)
	{
		if (step.getKind() == Step.Kind.PUT_BACK)
		{
			return putBack(step, player);
		}
		List<Entry> acts = entriesOf(step.getProgram()).collect(Collectors.toList());
		long beforeTheGear = acts.stream().map(Entry::getSubStep).takeWhile(act -> isAKill(act) || isAWalkInto(act)).count();
		acts.addAll((int) beforeTheGear, gearFor(step, step.getArea(), player).collect(Collectors.toList()));
		return acts.stream();
	}

	private static boolean isAKill(SubStep act)
	{
		return act.getOnlyWhen() != null && act.getOnlyWhen().getFact() != null;
	}

	private static boolean isAWalkInto(SubStep act)
	{
		return act.getDoneWhen() != null && act.getDoneWhen().getPlace() != null;
	}

	/** A STASH unit takes the gear out of the inventory, and what is worn only with the game's setting for it. */
	private Stream<Entry> putBack(Step step, PlayerState player)
	{
		List<Picture> gear = Transports.leavesOf(step.getNeeds())
			.flatMap(piece -> piece.getHas().getItems().stream().filter(item -> had(item, player) > 0).limit(1))
			.map(Picture::of)
			.distinct()
			.collect(Collectors.toList());
		boolean isTakenAsWorn = player.varbit(VarbitID.OPTION_HIDEY_HOLES_EQUIPPED) == 1;
		List<Picture> toTakeOff = gear.stream()
			.filter(piece -> !isTakenAsWorn && !player.getCarried().containsKey(piece.getItem()))
			.collect(Collectors.toList());
		return Stream.concat(listed(Line.TAKE_OFF, null, Where.WORN, toTakeOff).stream(),
			step.getProgram().stream().map(act -> new Entry(act, gear, null)));
	}

	/** What to take off and to put on. Where several items do, those carried. */
	private Stream<Entry> gearFor(Step step, Area area, PlayerState player)
	{
		Condition needs = step.getNeeds();
		if (needs == null)
		{
			return Stream.empty();
		}
		// Out of the inventory it is chosen as out of a bank: of several whole outfits one, and never a mix.
		List<Remembered.Seen> inventory = List.of(new Remembered.Seen(player.getCarried(), 0));
		Set<Integer> toPutOn = evaluator.toTake(needs, player, player.carryingAll(inventory).withCarriedWorn(), inventory).keySet();
		Stream<Integer> toTakeOff = evaluator.missing(needs, player).stream()
			.flatMap(Transports::leavesOf)
			.map(Condition::getEmpty)
			.filter(empty -> empty != null && empty.getSlot() != null)
			.map(empty -> player.getWornBySlot().get(empty.getSlot()));
		Target place = Target.builder().area(area).build();
		return Stream.of(listed(Line.TAKE_OFF, place, Where.WORN, toTakeOff.map(Picture::of).collect(Collectors.toList())),
			listed(Line.PUT_ON, place, Where.INVENTORY, toPutOn.stream().map(Picture::of).collect(Collectors.toList()))).flatMap(List::stream);
	}

	/** @param program null for none */
	private static Stream<Entry> entriesOf(List<SubStep> program)
	{
		return Stream.ofNullable(program).flatMap(List::stream).map(Guide::entryOf);
	}

	private static Entry entryOf(SubStep subStep)
	{
		return new Entry(subStep, List.of(), null);
	}

	private boolean isStillToDo(SubStep subStep, PlayerState player)
	{
		return (subStep.getOnlyWhen() == null || evaluator.holds(subStep.getOnlyWhen(), player))
			&& (subStep.getDoneWhen() == null || !evaluator.holds(subStep.getDoneWhen(), player));
	}

	/** While the bank's screen is open its list comes first, also once all of it is taken and the route has no stop any more. */
	private List<Entry> onTheRoute(Route route, Step step, PlayerState player)
	{
		Ahead ahead = aheadOn(route, player);
		Set<Integer> wornByThen = new HashSet<>(player.getWorn().keySet());
		return Stream.of(ahead.isStopAhead() ? List.<Entry>of() : ahead.getAtTheBank(), moves(ahead.getToTheNextPlace(), route, player, wornByThen),
				ahead.isStopAhead() ? ahead.getAtTheBank() : List.<Entry>of(), throughTheParts(ahead.getBeyond(), step, route, player, wornByThen))
			.flatMap(List::stream)
			.collect(Collectors.toList());
	}

	/** The moves, with the acts of each part where the route reaches its place. A part the route lags behind on comes at once. */
	private List<Entry> throughTheParts(List<Course.Stretch> beyond, Step step, Route route, PlayerState player, Set<Integer> wornByThen)
	{
		List<Step.Part> parts = step == null ? List.of() : routes.partsStillToDo(step, player);
		int behind = route.getStretches().size() - beyond.size();
		List<Integer> reachedAfter = route.getPartsAfterStretches();
		List<Entry> entries = new ArrayList<>();
		int from = 0;
		for (int part = 0; part < parts.size(); part++)
		{
			int to = part < reachedAfter.size() ? reachedAfter.get(part) - behind : from;
			entries.addAll(moves(beyond.subList(from, to), route, player, wornByThen));
			if (step.getKind() == Step.Kind.SKILL_CHALLENGE)
			{
				gearFor(step, parts.get(part).getPlace(), player).forEach(entries::add);
			}
			entriesOf(parts.get(part).getProgram()).forEach(entries::add);
			from = to;
		}
		entries.addAll(moves(beyond.subList(from, beyond.size()), route, player, wornByThen));
		return entries;
	}

	private Ahead aheadOn(Route route, PlayerState player)
	{
		List<Entry> atTheBank = atTheBank(route, player);
		List<Course.Stretch> stretches = route.getStretches();
		Route.BankStop stop = route.getStop();
		boolean isStopAhead = stop != null && !atTheBank.isEmpty();
		int from = stop == null || isStopAhead ? 0 : stop.getAfterStretches();
		int to = isStopAhead ? stop.getAfterStretches() : route.stretchesToTheNextPlace();
		List<Course.Stretch> stillToTake = Route.stillToTake(stretches.subList(from, to), player.getTile());
		return new Ahead(atTheBank, isStopAhead, afterTheLastRideTaken(stillToTake, player.getTile()), stretches.subList(to, stretches.size()));
	}

	/** A ride lands on the tile its row says, or beside it. The route itself is found again a tick after the landing. */
	private static List<Course.Stretch> afterTheLastRideTaken(List<Course.Stretch> stretches, WorldPoint tile)
	{
		int taken = stretches.size();
		while (taken > 0 && (stretches.get(taken - 1).getMove() == null || stretches.get(taken - 1).getTiles().get(1).distanceTo(tile) > 1))
		{
			taken--;
		}
		return stretches.subList(taken, stretches.size());
	}

	/**
	 * The one that carries the player now: the one they clicked, or one whose ends they are between on a tile nobody can
	 * stand on, as over stepping stones. Null for none.
	 */
	private Course.Crossing crossingUnderWay(Ahead ahead, WorldPoint tile)
	{
		boolean isStandable = walks.canStandOn(tile);
		return ahead.getToTheNextPlace().stream()
			.limit(1)
			.flatMap(underWay -> underWay.getCrossings().stream().filter(crossing -> crossing.equals(carriedOver) || !isStandable
				&& isBetween(tile, crossing.getTakenAt(), underWay.getTiles().get(underWay.getTiles().indexOf(crossing.getTakenAt()) + 1))))
			.findFirst()
			.orElse(null);
	}

	/** Nearer to each end than the ends are to each other. These may be on two floors, as a zip line's are. */
	static boolean isBetween(WorldPoint tile, WorldPoint from, WorldPoint landing)
	{
		int length = landing.distanceTo2D(from);
		return length <= LONGEST_RIDE && (tile.getPlane() == from.getPlane() || tile.getPlane() == landing.getPlane())
			&& tile.distanceTo2D(from) < length && tile.distanceTo2D(landing) < length;
	}

	/**
	 * The tiles from the player's on. Empty where a move comes first. The route is found again from every tile, so a tile
	 * it does not have is one just before its first.
	 */
	private static List<WorldPoint> walkUnderWay(Ahead ahead, WorldPoint tile)
	{
		if (ahead.getToTheNextPlace().isEmpty() || ahead.getToTheNextPlace().get(0).getMove() != null)
		{
			return List.of();
		}
		List<WorldPoint> tiles = ahead.getToTheNextPlace().get(0).getTiles();
		return tiles.subList(Math.max(0, tiles.indexOf(tile)), tiles.size());
	}

	/**
	 * The first crossing still to come. Null for none.
	 *
	 * @param passed the one under way, null for none
	 */
	private static Course.Crossing crossingOn(List<WorldPoint> walk, Ahead ahead, Course.Crossing passed)
	{
		return ahead.getToTheNextPlace().stream()
			.limit(1)
			.flatMap(underWay -> underWay.getCrossings().stream())
			.filter(crossing -> crossing != passed && walk.contains(crossing.getTakenAt()))
			.findFirst()
			.orElse(null);
	}

	private static Transport moveIn(Ahead ahead)
	{
		return Stream.of(ahead.getToTheNextPlace(), ahead.getBeyond())
			.flatMap(List::stream)
			.map(Course.Stretch::getMove)
			.filter(Objects::nonNull)
			.findFirst()
			.orElse(null);
	}

	/** The moves with what to put on before each. A walk has a line only where a teleport waits for it. */
	private List<Entry> moves(List<Course.Stretch> stretches, Route route, PlayerState player, Set<Integer> wornByThen)
	{
		List<Entry> entries = new ArrayList<>();
		for (int i = 0; i < stretches.size(); i++)
		{
			Course.Stretch stretch = stretches.get(i);
			Transport move = stretch.getMove();
			List<Picture> toPutOn = Stream.concat(stretch.getCrossings().stream().map(Course.Crossing::getRow), Stream.ofNullable(move))
				.flatMap(row -> route.getToPutOn().getOrDefault(row, List.of()).stream())
				.filter(wornByThen::add)
				.map(Picture::of)
				.collect(Collectors.toList());
			entries.addAll(listed(Line.PUT_ON, null, Where.INVENTORY, toPutOn));
			if (move != null)
			{
				if (isClickedOnWhatIsCarriedAtASpot(move))
				{
					entries.add(walkToTheSpotOf(move));
				}
				move.acts(hotkeys.keyOf(move, keyOf(move, player))).forEach(act -> entries.addAll(entriesOf(act, route, player)));
			}
			else if (i + 1 < stretches.size() && stretches.get(i + 1).isTeleport())
			{
				entries.add(walkOutFor(stretches.get(i + 1).getMove()));
			}
		}
		return entries;
	}

	/** An act that waits for items to be gone lists those that are held, but for what the stop at the bank takes. */
	private List<Entry> entriesOf(SubStep act, Route route, PlayerState player)
	{
		if (act.itemsToBeRidOf().findAny().isEmpty())
		{
			return List.of(entryOf(act));
		}
		Set<Integer> atTheBank = route.getStop() == null ? Set.of() : route.getStop().getDeposits().keySet();
		return listed(Line.DEPOSIT, act.getTarget(), null, act.itemsToBeRidOf()
			.filter(item -> had(item, player) > 0 && !atTheBank.contains(item))
			.map(Picture::of)
			.collect(Collectors.toList()));
	}

	static String keyOf(Transport move, PlayerState player)
	{
		if (move.getName().equals(PortalNexus.NAME))
		{
			return PortalNexus.keyOf(move, player);
		}
		return isClickedWorn(move.getTarget(), player) ? Strings.emptyToNull(move.getTarget().getWornKey()) : move.getKey();
	}

	/** A carried item is marked before a worn one. */
	private static boolean isClickedWorn(Target target, PlayerState player)
	{
		return target != null && target.getWornKey() != null
			&& target.getItems().stream().noneMatch(player.getCarried()::containsKey)
			&& target.getItems().stream().anyMatch(player.getWorn()::containsKey);
	}

	private Entry walkOutFor(Transport teleport)
	{
		int level = Transports.deepestWildernessOf(teleport);
		Condition isShallowEnough = Condition.builder().place(new Condition.Place(null, level, false)).build();
		String line = lineOf(level == 0 ? Line.WALK_OUT_OF_THE_WILDERNESS : Line.WALK_TO_WILDERNESS_LEVEL, level);
		return entryOf(new SubStep(line, null, isShallowEnough, null));
	}

	private static boolean isClickedOnWhatIsCarriedAtASpot(Transport move)
	{
		Target target = move.getTarget();
		return move.getStart() != null && target != null && target.getItems() != null
			&& target.getObjects() == null && target.getNpcs() == null;
	}

	private Entry walkToTheSpotOf(Transport move)
	{
		Condition isThere = Condition.builder().place(new Condition.Place(move.getStart(), null, false)).build();
		return entryOf(new SubStep(lineOf(Line.WALK_TO_TELEPORT_SPOT), Target.builder().area(move.getStart()).build(), isThere, null));
	}

	/** What to take off, to deposit and to withdraw, in that order: a deposit frees the slots a withdrawal needs. */
	private List<Entry> atTheBank(Route route, PlayerState player)
	{
		Map<Integer, Integer> deposits = route.getStop() == null ? Map.of() : route.getStop().getDeposits();
		List<Picture> toTakeOff = new ArrayList<>();
		List<Picture> toDeposit = new ArrayList<>();
		deposits.forEach((item, amount) ->
		{
			int stillToDeposit = Math.min(amount, had(item, player));
			if (stillToDeposit > player.getCarried().getOrDefault(item, 0))
			{
				toTakeOff.add(Picture.of(item));
			}
			if (stillToDeposit > 0)
			{
				toDeposit.add(new Picture(item, stillToDeposit == 1 ? null : Picture.inShort(stillToDeposit, RoundingMode.UP),
					stillToDeposit, stillToDeposit));
			}
		});
		List<Picture> toWithdraw = toWithdraw(route, player);
		boolean isAllTaken = toWithdraw.stream().allMatch(Picture::isTaken);
		boolean isOpen = player.isBankOpen();
		Target toOpen = isOpen || route.getStop() == null ? null : route.getStop().getBank().getTarget();
		return Stream.of(listed(Line.TAKE_OFF, null, Where.WORN, toTakeOff),
				listed(Line.DEPOSIT, toOpen, isOpen ? Where.INVENTORY : null, toDeposit),
				listed(Line.WITHDRAW, toOpen, isOpen ? Where.BANK : null, isAllTaken && !isOpen ? List.of() : toWithdraw))
			.flatMap(List::stream)
			.collect(Collectors.toList());
	}

	/** What the route asks from the bank, and what was taken there though the route asks it no more. */
	private List<Picture> toWithdraw(Route route, PlayerState player)
	{
		Map<Integer, Integer> asked = askedOfTheBank(route);
		return wantedByItem.entrySet().stream()
			.map(wanted -> new Picture(wanted.getKey(), Picture.inShort(had(wanted.getKey(), player), RoundingMode.DOWN)
					+ "/" + Picture.inShort(wanted.getValue(), RoundingMode.UP), wanted.getValue(),
				wanted.getValue() - had(wanted.getKey(), player)))
			.filter(picture -> picture.isTaken() || asked.containsKey(picture.getItem()))
			.collect(Collectors.toList());
	}

	/**
	 * The route counts from what the player had when it was asked for, and lags behind what they take. So how many of an
	 * item are wanted is set only while none of it was taken.
	 */
	private void rememberWhatIsWanted(PlayerState player, Routes.Answer answer)
	{
		if (beforeTheBank == null || !player.isBankOpen() && answer != lastAnswerAtTheBank)
		{
			wantedByItem.clear();
			beforeTheBank = player;
		}
		if (player.isBankOpen())
		{
			lastAnswerAtTheBank = answer;
		}
		askedOfTheBank(answer.getRoute()).forEach((item, amount) ->
		{
			if (had(item, player) == had(item, beforeTheBank))
			{
				wantedByItem.put(item, had(item, player) + amount);
			}
		});
	}

	/** By item, from whichever storage it comes. */
	private static Map<Integer, Integer> askedOfTheBank(Route route)
	{
		return route == null || route.getStop() == null ? Map.of() : route.getStop().getWithdrawals().stream()
			.collect(Collectors.toMap(Route.Withdrawal::getItem, Route.Withdrawal::getAmount, Integer::sum, LinkedHashMap::new));
	}

	private static int had(int item, PlayerState player)
	{
		return player.getCarried().getOrDefault(item, 0) + player.getWorn().getOrDefault(item, 0);
	}

	/** @param toOpen what is clicked first, where the items cannot be clicked yet */
	private List<Entry> listed(Line line, Target toOpen, Where where, List<Picture> pictures)
	{
		return pictures.isEmpty() ? List.of() : List.of(new Entry(new SubStep(lineOf(line), toOpen, null, null), pictures, where));
	}

	public String lineOf(Line line, Object... numbers)
	{
		return String.format(wordsByKey.get(line.name()).getLine(), numbers);
	}

	/** What is said in place of a sub-step. Null where the words are none. */
	private Shown inWords(Enum<?> why, Stream<Condition> lacking)
	{
		Words words = wordsByKey.get(why.name());
		List<Condition> missing = words.isMissingNamed() ? lacking.filter(Objects::nonNull).collect(Collectors.toList()) : List.of();
		List<String> notes = missing.isEmpty() ? words.getNotes() : List.of();
		boolean hasALine = words.getLine() != null && (!words.isMissingNamed() || !missing.isEmpty());
		if (!hasALine && notes.isEmpty())
		{
			return null;
		}
		return new Shown(hasALine ? entryOf(new SubStep(words.getLine(), null, null, null)) : null, null,
			notes, missing.isEmpty() ? null : Condition.builder().all(missing).build(), null, null, null, List.of());
	}

	/** What the guide says of its own accord, each with its words in the baked file. */
	public enum Line
	{
		PUT_ON, TAKE_OFF, DEPOSIT, WITHDRAW, WALK_TO_WILDERNESS_LEVEL, WALK_OUT_OF_THE_WILDERNESS, WALK_TO_TELEPORT_SPOT,
		WILDERNESS_LEVEL, DATA_NOT_LOADED,
		/** For what the player lacks that is no item, level or quest, and that no source has words for. */
		NOT_NAMED
	}

	@Value
	public static class Words
	{
		/** The name of a reason for no route, or of a line of the guide's own. */
		String key;
		/** Null where there is none. */
		String line;
		List<String> notes;
		/** Whether what the player lacks goes under the line, in place of the notes. The line is left out where nothing is lacking. */
		boolean missingNamed;
		/** The step the notes are a warning at, by its key, and when they are. Null for every other. */
		String step;
		Condition onlyWhen;
	}

	@Value
	public static class NeedInWords
	{
		Condition need;
		/** What the words are listed under, as a name under "Quest". Null for a sentence that stands by itself. */
		String list;
		String words;
	}

	/** The stretches of a route the player has not behind them, parted at the bank or the first place still to go to. */
	@Value
	private static class Ahead
	{
		List<Entry> atTheBank;
		boolean stopAhead;
		List<Course.Stretch> toTheNextPlace;
		List<Course.Stretch> beyond;
	}

	/** What there is to show at a tick. */
	@Value
	public static class Shown
	{
		/** Null where there is only a danger or notes. */
		Entry now;
		String danger;
		List<String> notes;
		Condition missing;
		/** The next sub-step still to do. Null for none. */
		SubStep after;
		/** The door, stairs or other crossing next on the walk. Null for none. */
		Course.Crossing crossing;
		/** The next teleport or ride still to take. Null for none. */
		Transport move;
		/** The tiles from the player's to the next move, the bank or the place. Empty where there is nowhere to walk. */
		List<WorldPoint> walk;

		/** On a walk that needs no line there is nothing for the box, and still a door to mark. */
		public boolean saysNothing()
		{
			return now == null && danger == null && notes.isEmpty() && missing == null;
		}

		/** The act for now, and of two emotes the second as well: one tab shows both. */
		public Stream<Entry> actsToMark()
		{
			return isAnEmote(now.getSubStep()) && isAnEmote(after) ? Stream.of(now, entryOf(after)) : Stream.of(now);
		}

		private static boolean isAnEmote(SubStep act)
		{
			return act != null && act.getTarget() != null && act.getTarget().getEmote() != null;
		}
	}

	/** A sub-step of the list with its pictures. */
	@Value
	public static class Entry
	{
		SubStep subStep;
		List<Picture> pictures;
		/** Where the pictures' items are clicked. Null where there are none, and while something else is clicked first. */
		Where where;

		public Target getTarget()
		{
			return subStep.getTarget();
		}

		public List<Integer> itemsToClick()
		{
			return pictures.stream().filter(picture -> !picture.isTaken()).map(Picture::getItem).collect(Collectors.toList());
		}
	}

	public enum Where
	{
		BANK, INVENTORY, WORN
	}

	@Value
	public static class Picture
	{
		int item;
		/** "0/1" had of wanted, or "3". Null for none. */
		String count;
		int wanted;
		/** How many are still to click for. */
		int left;

		/** One, without a count. */
		private static Picture of(int item)
		{
			return new Picture(item, null, 1, 1);
		}

		public boolean isTaken()
		{
			return left <= 0;
		}

		/** "3.2K" for 3200. What is wanted is to be rounded up, so that taking the count shown is enough. */
		public static String inShort(int count, RoundingMode rounding)
		{
			int thousands = (String.valueOf(count).length() - 1) / 3;
			return BigDecimal.valueOf(count, 3 * thousands).setScale(Math.min(thousands, 1), rounding).stripTrailingZeros().toPlainString()
				+ List.of("", "K", "M", "B").get(thousands);
		}
	}
}
