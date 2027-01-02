package com.cluehelper.route;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.MadeUpAccount;
import com.cluehelper.TheJudge;
import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.*;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.travel.*;
import com.google.inject.Guice;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;
import java.util.stream.*;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;
import net.runelite.http.api.RuneLiteAPI;

/**
 * Plans cases with v2, with a stop at a bank and without, and sets each beside the judge's answer. A case passes when
 * v2's route is as quick, on v2's own times, as the judge's route on those times: the judge's teleports as v2's rows,
 * its stop as v2's stop for what those rows ask from the bank, and v2's own course between them. What a stop takes out
 * for a crossing or a ride of the course is left out on both sides: the judge's route is priced over v2's course, whose
 * rows the judge does not name. Another bank, other teleports and a stop only one side makes are listed and no failure.
 * A slower route, a move of the judge that v2 cannot make, another place walked to and a route only one side has is a
 * difference. Where the judge says the account cannot do the step, v2 routes there all the same, and that is no
 * difference.
 * It keeps floods between cases, so a thread takes one of its own.
 */
final class JudgeComparison
{
	static final String WITH_THE_BANK = "with the bank: ";
	static final String THE_SAME_ROUTE = "the same route";
	/** For a side that makes no move the other does not. */
	static final String NO_MOVE = "-";
	/** The judge's stop is priced as a stop at a bank that is not open yet: the judge never starts at an open bank. */
	private static final Bank THE_JUDGES_BANK = new Bank("the judge's bank", null, null, false, null);
	private static final String NO_ROUTE = "no route";
	private static final String WALK = "WALK";
	private static final String TELEPORT = "TELEPORT";
	private static final String TELEPORT_AFTER_A_SWAP = "SWAP_TELEPORT";
	private static final String SPELLBOOK_CHANGE = "SPELLBOOK_CHANGE";
	private static final String WILDERNESS_EXIT = "WILDERNESS_EXIT";
	private static final String BANK = "BANK";
	static final String NEITHER = "neither has a route";
	private static final String ONLY_THE_JUDGE = "only the judge has a route";
	private static final String ONLY_V2 = "only v2 has a route";
	private static final String NOT_A_MOVE_OF_V2 = "the judge's first move is none v2 can make";
	private static final String NOT_A_ROUTE_OF_V2 = "the judge's route through the bank is none v2 can make";
	private static final String ANOTHER_PLACE = "the judge walks to another place";
	private static final String ANOTHER_LIST = "the same route, another list";
	private static final String SLOWER = "slower";
	/** What a step's place and what it asks decide, whatever either side moves by: these name no move. */
	private static final Set<String> OF_THE_STEP = Set.of(ONLY_THE_JUDGE, NOT_A_MOVE_OF_V2, NOT_A_ROUTE_OF_V2, ANOTHER_PLACE);
	// The judge lands some teleports one to three tiles from where v2 does.
	private static final int TILES_BETWEEN_THE_TWO_LANDINGS = 3;
	// The judge has one tile for a place, at most this far from one of v2's spots.
	private static final int TILES_FROM_A_SPOT_THE_JUDGE_ENDS = 6;
	private static final String BETWEEN_LEGS = " >> ";
	private static final String WITHIN_A_LEG = " | ";
	private static final String BETWEEN_WITHDRAWALS = ", ";
	private static final String BEFORE_THE_DESTINATION = ":";

	private final Map<String, Step> stepByKey;
	private final Map<String, MadeUpAccount> accountByName;
	private final CollisionMap map;
	private final List<Transport> ridesOfV2;
	private final SettingsOfV2 settings = new SettingsOfV2(true);
	private final SettingsOfV2 settingsWithoutTheBank = new SettingsOfV2(false);
	private final Routes routes = new Routes();
	private final Routes withoutTheBankUsed = new Routes();
	// What an account can use at a start, and what a route can begin with there, are the same whatever the step: the
	// judge never stops for a step's own items, so v2 is asked with none.
	private final Map<String, Routes.Question> judgedByAccountAndTile = new HashMap<>();
	private final Map<String, Routes.Question> withoutTheBankByAccountAndTile = new HashMap<>();
	private final Map<String, RouteSearch.Start> startByAccountAndTile = new HashMap<>();
	private WorldPoint judgesBank;
	private OpenRows rowsToTheJudgesBank;
	private WalkCosts costsToTheJudgesBank;

	JudgeComparison() throws IOException, InterruptedException
	{
		BakedFile bakedFile = new BakedFile(RuneLiteAPI.GSON);
		stepByKey = bakedFile.load("steps", Step.class).stream().collect(Collectors.toMap(Step::getKey, step -> step));
		accountByName = MadeUpAccount.all().stream().collect(Collectors.toMap(MadeUpAccount::getName, account -> account));
		try (InputStream file = BakedFile.class.getResourceAsStream("collision-map.bin"))
		{
			map = CollisionMap.read(file);
		}
		ridesOfV2 = bakedFile.load("transports", Transport.class).stream()
			.filter(row -> row.getStart() != null)
			.collect(Collectors.toList());
		routes.walks = loadedWalks();
		routes.evaluator = new Evaluator();
		routes.transports = UsableTransportsTest.loadedTransports();
		routes.deathCosts = RoutesTest.costingNothing();
		routes.config = settings;
		withoutTheBankUsed.walks = routes.walks;
		withoutTheBankUsed.evaluator = routes.evaluator;
		withoutTheBankUsed.transports = routes.transports;
		withoutTheBankUsed.deathCosts = routes.deathCosts;
		withoutTheBankUsed.config = settingsWithoutTheBank;
	}

	/** Gives a case as asked without a stop at a bank and as asked with one allowed. */
	List<Compared> compared(Case aCase, Case withTheBankAllowed)
	{
		MadeUpAccount account = accountByName.get(aCase.account);
		PlayerState player = account.playerStateAt(aCase.start);
		List<Area> places = routes.placesStillToDo(stepByKey.get(aCase.step), player);
		// What can be used on the way to a part before the last is judged only for a step that has one.
		String accountAndTile = aCase.account + written(aCase.start) + places.size();
		settings.spellbookChanges = TheJudge.spellbookChangesFor(account);
		settingsWithoutTheBank.spellbookChanges = settings.spellbookChanges;
		Routes.Question judged = judgedByAccountAndTile.computeIfAbsent(accountAndTile, asked -> routes.questionOf(places, null, player));
		Routes.Question judgedWithoutTheBank = withoutTheBankByAccountAndTile.computeIfAbsent(accountAndTile, asked ->
			withoutTheBankUsed.questionOf(places, null, player));
		Routes.CanUse now = new Routes.Question(places, null, null, null, null, null, null, null).toThePlace(0, judged.getNow());
		RouteSearch.Start start = startByAccountAndTile.computeIfAbsent(accountAndTile, asked ->
			routes.startOf(aCase.start, now.getTeleports(), now.getToPutOn(), now.getRows()));
		Routes.Question withoutTheBank = askedFrom(aCase.start, places, judgedWithoutTheBank);
		Routes.Question withTheBank = askedFrom(aCase.start, places, judged);
		Route ofV2 = routes.searchFor(withoutTheBank, null).getRoute();
		Route ofV2WithTheBank = routes.searchFor(withTheBank, null).getRoute();
		boolean slowerWithTheBank = ofV2 != null && (ofV2WithTheBank == null || rankOf(ofV2WithTheBank, withTheBank) > rankOf(ofV2, withoutTheBank));
		return List.of(
			compared(aCase, "", withoutTheBank, start, ofV2, false),
			compared(withTheBankAllowed, WITH_THE_BANK, withTheBank, start, ofV2WithTheBank, slowerWithTheBank));
	}

	private static Routes.Question askedFrom(WorldPoint start, List<Area> places, Routes.Question judged)
	{
		return new Routes.Question(places, start, judged.getNow(), judged.getAfterTheBank(), judged.getSupplies(), Risk.NONE,
			ClueHelperConfig.SaveConsumables.OFF, ClueHelperConfig.AvoidWilderness.NEVER);
	}

	static Walks loadedWalks() throws InterruptedException
	{
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
		Walks walks = Guice.createInjector(binder -> binder.bind(ScheduledExecutorService.class).toInstance(executor))
			.getInstance(Walks.class);
		walks.load();
		executor.shutdown();
		executor.awaitTermination(1, TimeUnit.MINUTES);
		return walks;
	}

	private Compared compared(Case aCase, String which, Routes.Question asked, RouteSearch.Start start, Route ofV2, boolean slowerThanWithoutAStop)
	{
		TheJudge.Route ofTheJudge = aCase.answer.getRoute();
		boolean passesByAPart = ofTheJudge != null && ofV2 != null && !goesToThePartsBeforeTheLast(ofTheJudge, asked.getPlaces());
		OptionalInt onV2sTimes = ofTheJudge == null || ofV2 == null || passesByAPart ? OptionalInt.empty() : rankOnV2sTimes(ofTheJudge, asked, start);
		int slowerBy = onV2sTimes.isEmpty() ? 0 : rankLessWhatTheCourseAsksFromTheBank(ofV2, asked) - onV2sTimes.getAsInt();
		String verdict = ofTheJudge == null && ofV2 == null ? NEITHER
			: ofV2 == null ? ONLY_THE_JUDGE
			: ofTheJudge == null ? aCase.answer.getWhyNoRoute().isEmpty() ? ONLY_V2 : "only v2: the judge says the step cannot be done"
			: passesByAPart ? ANOTHER_PLACE
			: onV2sTimes.isEmpty() ? stopOf(ofTheJudge).isPresent() ? NOT_A_ROUTE_OF_V2 : NOT_A_MOVE_OF_V2
			: !endsBeside(asked.getPlaces().get(asked.getPlaces().size() - 1), lastTileOf(ofTheJudge, aCase.start)) ? ANOTHER_PLACE
			: (slowerBy > 0 ? SLOWER : slowerBy < 0 ? "quicker" : "as quick") + ", " + whatDiffers(ofTheJudge, ofV2);
		boolean anotherList = verdict.endsWith(ANOTHER_LIST);
		boolean isTheStepsOwn = OF_THE_STEP.contains(verdict);
		List<Move> movesOfV2 = ofV2 == null || isTheStepsOwn ? List.of() : movesOf(ofV2, anotherList);
		List<Move> movesOfTheJudge = ofTheJudge == null || isTheStepsOwn ? List.of() : movesOf(ofTheJudge).stream()
			.filter(move -> !anotherList || movesOfV2.stream().anyMatch(ofTheOther -> isNear(ofTheOther.landing, move.landing)))
			.collect(Collectors.toList());
		String onlyTheJudges = firstNotAmong(movesOfV2, movesOfTheJudge, anotherList);
		return new Compared(aCase.account, aCase.step, written(aCase.start), which, verdict, slowerBy, slowerThanWithoutAStop,
			anotherList && onlyTheJudges.equals(NO_MOVE) ? "item " + shortOnV2sList(ofV2.getStop(), ofTheJudge).findFirst().orElseThrow() : onlyTheJudges,
			firstNotAmong(movesOfTheJudge, movesOfV2, anotherList),
			ofTheJudge == null ? NO_ROUTE + ": " + aCase.answer.getWhyNoRoute() : inWords(ofTheJudge), ofV2 == null ? NO_ROUTE : inWords(ofV2));
	}

	/**
	 * The name of the first move that the other side does not make. Two routes over the same landings differ only by what
	 * is taken there, so for those the names of the teleports are set side by side too.
	 */
	private static String firstNotAmong(List<Move> ofTheOther, List<Move> moves, boolean byNameToo)
	{
		return moves.stream()
			.filter(move -> ofTheOther.stream().noneMatch(other -> isNear(move.landing, other.landing) && (!byNameToo || move.whatIsUsed().equals(other.whatIsUsed()))))
			.map(Move::getName)
			.findFirst()
			.orElse(NO_MOVE);
	}

	private static List<Move> movesOf(TheJudge.Route route)
	{
		return route.getLegs().stream()
			.filter(leg -> !Set.of(WALK, BANK, WILDERNESS_EXIT, SPELLBOOK_CHANGE).contains(leg.getKind()))
			.map(leg -> new Move(leg.getName(), leg.getTo()))
			.collect(Collectors.toList());
	}

	private static List<Move> movesOf(Route route, boolean withoutItsRides)
	{
		return route.getStretches().stream()
			.filter(stretch -> stretch.getMove() != null && !(withoutItsRides && stretch.getMove().getStart() != null))
			.map(stretch -> new Move(nameOf(stretch.getMove()), RouteSearch.lastTileOf(List.of(stretch))))
			.collect(Collectors.toList());
	}

	private static String nameOf(Transport move)
	{
		return move.getName() + (move.getDestination() == null ? "" : BEFORE_THE_DESTINATION + " " + move.getDestination());
	}

	private static int rankLessWhatTheCourseAsksFromTheBank(Route ofV2, Routes.Question asked)
	{
		Route.BankStop stop = ofV2.getStop();
		if (stop == null)
		{
			return rankOf(ofV2, asked);
		}
		Set<Integer> takenForTheTeleports = ofV2.rowsAfterTheStop().stream()
			.filter(row -> row.getStart() == null)
			.flatMap(row -> asked.getAfterTheBank().getToTake().getOrDefault(row, Map.of()).keySet().stream())
			.collect(Collectors.toSet());
		return rankOf(ofV2, asked) - stop.halfTicks() + Route.BankStop.halfTicksToTake(stop.getBank(), takenForTheTeleports);
	}

	/**
	 * What the route search ranks a route by where nothing is saved: its time, with the price of each cape's spellbook
	 * change it makes. The judge knows no such price, so a route that keeps a cape's change is slower than the judge's
	 * and no worse.
	 */
	private static int rankOf(Route route, Routes.Question asked)
	{
		return RouteSearch.rankOf(route, feeOf(asked), row -> asked.getSupplies().afterTheStop().feeOf(row, asked.getSaving()));
	}

	private static ToIntFunction<Transport> feeOf(Routes.Question asked)
	{
		return row -> asked.getSupplies().feeOf(row, asked.getSaving());
	}

	/**
	 * What the judge's route ranks at on v2's times, a cape's spellbook change at its price: before its stop, after it and past the place of each part, the teleports it takes
	 * at once as v2's rows and v2's own course from where they land; its stop as v2's stop for what those rows ask from
	 * the bank, which can be other items than the judge takes out. Empty where v2 has no such teleport or no course.
	 */
	private OptionalInt rankOnV2sTimes(TheJudge.Route ofTheJudge, Routes.Question asked, RouteSearch.Start start)
	{
		// The judge's change by a cape is a leg of its own, made where the player stands: in v2 it is part of the teleport after it.
		// A walk of no tiles would stand between two teleports the judge takes one after the other.
		List<TheJudge.Leg> legs = ofTheJudge.getLegs().stream()
			.filter(leg -> !leg.getKind().equals(SPELLBOOK_CHANGE) && !(leg.getKind().equals(WALK) && leg.getFrom().equals(leg.getTo())))
			.collect(Collectors.toList());
		if (stopOf(ofTheJudge).isPresent() && asked.getAfterTheBank() == null)
		{
			return OptionalInt.empty();
		}
		Map<Transport, Map<Integer, Condition.Has>> toTake = asked.getAfterTheBank() == null ? Map.of() : asked.getAfterTheBank().getToTake();
		Routes.CanUse canUse = asked.getNow();
		RouteSearch.Start from = start;
		List<Transport> takenAfterTheStop = new ArrayList<>();
		int halfTicks = 0;
		int place = 0;
		int firstLeg = 0;
		for (int leg = 0; leg < legs.size(); leg++)
		{
			WorldPoint to = legs.get(leg).getTo();
			boolean isTheStop = legs.get(leg).getKind().equals(BANK);
			boolean endsAPart = leg == legs.size() - 1 || place < asked.getPlaces().size() - 1 && leg == lastLegTo(asked.getPlaces().get(place), legs);
			if (!isTheStop && !endsAPart)
			{
				continue;
			}
			OpenRows rows = asked.toThePlace(place, canUse).getRows();
			WalkCosts costs = isTheStop ? costsToTheJudgesBank(to, rows) : routes.walks.costsTo(asked.getPlaces().get(place), rows).orElseThrow();
			boolean afterTheStop = canUse != asked.getNow();
			Optional<RouteSearch.FirstMove> way = wayToBegin(legs.subList(firstLeg, isTheStop ? leg : leg + 1), from, costs, feeOf(asked),
				one -> one.rank() + (afterTheStop ? halfTicksToTake(toTake, one.teleports()) : 0));
			if (way.isEmpty())
			{
				return OptionalInt.empty();
			}
			halfTicks += way.get().rank();
			firstLeg = leg + 1;
			if (afterTheStop)
			{
				takenAfterTheStop.addAll(way.get().teleports());
			}
			if (isTheStop)
			{
				canUse = asked.getAfterTheBank().getCanUse();
				Routes.CanUse then = asked.toThePlace(place, canUse);
				from = new RouteSearch.Start(to, routes.evaluator.wildernessLevelOf(to), then.getTeleports(), List.of(), then.getToPutOn());
			}
			else if (++place < asked.getPlaces().size())
			{
				Routes.CanUse then = asked.toThePlace(place, canUse);
				List<Course.Stretch> course = costs.courseFrom(way.get().getLanding()).orElseThrow().getStretches();
				from = routes.startOf(course.isEmpty() ? way.get().getLanding() : RouteSearch.lastTileOf(course), then.getTeleports(), then.getToPutOn(), then.getRows());
			}
		}
		return OptionalInt.of(halfTicks + (stopOf(ofTheJudge).isPresent() ? halfTicksToTake(toTake, takenAfterTheStop) : 0));
	}

	private static int halfTicksToTake(Map<Transport, Map<Integer, Condition.Has>> toTake, List<Transport> teleports)
	{
		return Route.BankStop.halfTicksToTake(THE_JUDGES_BANK, teleports.stream()
			.flatMap(teleport -> toTake.getOrDefault(teleport, Map.of()).keySet().stream())
			.collect(Collectors.toSet()));
	}

	/**
	 * The leg of the judge's that leads to the place of a part before the last. Its routes carry no mark of it: it is the
	 * last leg but the route's own last that ends beside one of the place's spots.
	 */
	private static int lastLegTo(Area place, List<TheJudge.Leg> legs)
	{
		return IntStream.range(0, legs.size() - 1)
			.filter(leg -> endsBeside(place, legs.get(leg).getTo()))
			.max()
			.orElseThrow();
	}

	private static boolean goesToThePartsBeforeTheLast(TheJudge.Route ofTheJudge, List<Area> places)
	{
		List<TheJudge.Leg> legs = ofTheJudge.getLegs();
		return places.stream().limit(places.size() - 1)
			.allMatch(place -> legs.stream().limit(legs.size() - 1).anyMatch(leg -> endsBeside(place, leg.getTo())));
	}

	private static boolean endsBeside(Area place, WorldPoint tile)
	{
		return place.getRectangles().stream().flatMap(Area.Rectangle::tiles).anyMatch(spot ->
			spot.getPlane() == tile.getPlane() && spot.distanceTo2D(tile) <= TILES_FROM_A_SPOT_THE_JUDGE_ENDS);
	}

	private static WorldPoint lastTileOf(TheJudge.Route route, WorldPoint start)
	{
		return route.getLegs().isEmpty() ? start : route.getLegs().get(route.getLegs().size() - 1).getTo();
	}

	/**
	 * v2's way to begin that the judge's legs begin with, its course to the end included: the two teleports the judge
	 * takes one after the other, or the second alone where v2 can take it without the first; else the judge's first; else
	 * on foot where its first move is one it walked to or a ride of v2's catalog, which v2 has on its course. Empty where
	 * the judge begins with a teleport v2 does not have.
	 */
	private Optional<RouteSearch.FirstMove> wayToBegin(List<TheJudge.Leg> legs, RouteSearch.Start start, WalkCosts costs,
		ToIntFunction<Transport> feeOf, ToIntFunction<RouteSearch.FirstMove> rankOf)
	{
		// The judge's way can rank far behind v2's best.
		costs.settleTo(WalkCosts.EVERY_COST);
		List<RouteSearch.FirstMove> waysOfV2 = RouteSearch.firstMoves(start, costs, feeOf);
		Optional<RouteSearch.FirstMove> onFoot = waysOfV2.stream().filter(way -> way.getTeleport() == null).findFirst();
		List<TheJudge.Leg> moves = legs.stream().filter(JudgeComparison::isATeleport).collect(Collectors.toList());
		if (moves.isEmpty())
		{
			return onFoot;
		}
		TheJudge.Leg first = moves.get(0);
		boolean takenAtOnce = legs.subList(0, legs.indexOf(first)).stream().allMatch(leg -> leg.getKind().equals(WILDERNESS_EXIT)
			|| leg.getKind().equals(WALK) && legs.get(legs.indexOf(leg) + 1).getKind().equals(WILDERNESS_EXIT));
		if (moves.size() > 1 && legs.indexOf(moves.get(1)) == legs.indexOf(first) + 1)
		{
			WorldPoint thenTo = moves.get(1).getTo();
			Optional<RouteSearch.FirstMove> byBoth = RouteSearch.firstMoves(withOnlyTheTeleportsTo(List.of(first.getTo(), thenTo), start), costs, feeOf).stream()
				.filter(way -> way.getTeleport() != null && isNear(way.getLanding(), thenTo)
					&& (way.getTeleportBefore() == null || isNear(way.getTeleportBefore().getTransport().getLanding().aTile(), first.getTo())))
				.min(Comparator.comparing((RouteSearch.FirstMove way) -> way.getTeleportBefore() == null).thenComparingInt(rankOf));
			if (byBoth.isPresent() || takenAtOnce && !isARideOfV2(thenTo))
			{
				return byBoth;
			}
		}
		Optional<RouteSearch.FirstMove> byTheFirst = waysOfV2.stream()
			.filter(way -> way.getTeleport() != null && way.getTeleportBefore() == null && isNear(way.getLanding(), first.getTo()))
			.min(Comparator.comparingInt(rankOf));
		return byTheFirst.isPresent() || takenAtOnce && !isARideOfV2(first.getTo()) ? byTheFirst : onFoot;
	}

	/**
	 * For each second teleport v2 weighs only the quickest first one: with no others to choose from, it weighs the two the
	 * judge takes.
	 */
	private static RouteSearch.Start withOnlyTheTeleportsTo(List<WorldPoint> landings, RouteSearch.Start start)
	{
		return new RouteSearch.Start(start.getTile(), start.getWildernessLevel(), start.getTeleports().stream()
			.filter(teleport -> landings.stream().anyMatch(landing -> isNear(teleport.getTransport().getLanding().aTile(), landing)))
			.collect(Collectors.toList()), start.getWaysOut(), start.getToPutOn());
	}

	private boolean isARideOfV2(WorldPoint landing)
	{
		return ridesOfV2.stream().anyMatch(ride -> isNear(ride.getLanding().aTile(), landing));
	}

	/** One flood for the cases that follow each other to the same bank with the same rows; none is kept beyond that. */
	private WalkCosts costsToTheJudgesBank(WorldPoint bank, OpenRows rows)
	{
		if (!bank.equals(judgesBank) || !rows.equals(rowsToTheJudgesBank))
		{
			judgesBank = bank;
			rowsToTheJudgesBank = rows;
			costsToTheJudgesBank = new Flood(map, rows).to(Map.of(bank, 0));
		}
		return costsToTheJudgesBank;
	}

	/** A spell the judge casts after Spellbook Swap is one leg, as v2's teleport after a spellbook change is one row. */
	private static boolean isATeleport(TheJudge.Leg leg)
	{
		return leg.getKind().equals(TELEPORT) || leg.getKind().equals(TELEPORT_AFTER_A_SWAP);
	}

	private static Optional<TheJudge.Leg> stopOf(TheJudge.Route ofTheJudge)
	{
		return ofTheJudge.getLegs().stream().filter(leg -> leg.getKind().equals(BANK)).findFirst();
	}

	/** What is listed and no failure: where the two stop, and whether they take the same teleports from anywhere. */
	private static String whatDiffers(TheJudge.Route ofTheJudge, Route ofV2)
	{
		Optional<TheJudge.Leg> stopOfTheJudge = stopOf(ofTheJudge);
		Route.BankStop stopOfV2 = ofV2.getStop();
		if (stopOfTheJudge.isPresent() != (stopOfV2 != null))
		{
			return stopOfV2 == null ? "a stop only the judge makes" : "a stop only v2 makes";
		}
		List<WorldPoint> landingsOfV2 = ofV2.getStretches().stream()
			.filter(stretch -> stretch.getMove() != null && stretch.getMove().getStart() == null)
			.map(stretch -> stretch.getTiles().get(1))
			.collect(Collectors.toList());
		// Every teleport of v2 is among the judge's moves in order: the judge's rides are moves too, v2's are not.
		Iterator<TheJudge.Leg> movesOfTheJudge = ofTheJudge.getLegs().stream().filter(JudgeComparison::isATeleport).iterator();
		boolean sameTeleports = landingsOfV2.stream().allMatch(landing ->
		{
			while (movesOfTheJudge.hasNext())
			{
				if (isNear(landing, movesOfTheJudge.next().getTo()))
				{
					return true;
				}
			}
			return false;
		});
		boolean sameBank = stopOfV2 == null || stopOfV2.getTile().equals(stopOfTheJudge.get().getTo());
		if (!sameBank || !sameTeleports)
		{
			return !sameBank ? "another bank" : "other teleports";
		}
		return stopOfV2 == null || shortOnV2sList(stopOfV2, ofTheJudge).findAny().isEmpty() ? THE_SAME_ROUTE : ANOTHER_LIST;
	}

	/** The items the judge takes out that v2's list has none or fewer of. */
	private static Stream<Integer> shortOnV2sList(Route.BankStop stopOfV2, TheJudge.Route ofTheJudge)
	{
		Map<Integer, Integer> ofV2 = stopOfV2.getWithdrawals().stream()
			.collect(Collectors.toMap(Route.Withdrawal::getItem, Route.Withdrawal::getAmount, Integer::sum));
		return ofTheJudge.getWithdrawn().stream()
			.filter(taken -> ofV2.getOrDefault(taken.getItem(), 0) < taken.getQuantity())
			.map(TheJudge.Withdrawal::getItem);
	}

	private static boolean isNear(WorldPoint landing, WorldPoint landingOfTheJudge)
	{
		return landing.getPlane() == landingOfTheJudge.getPlane() && landing.distanceTo2D(landingOfTheJudge) <= TILES_BETWEEN_THE_TWO_LANDINGS;
	}

	private static String inWords(Route route)
	{
		List<String> lines = route.getStretches().stream()
			.map(stretch -> (stretch.getMove() == null ? "Walk" : nameOf(stretch.getMove()))
				+ " to " + written(stretch.getTiles().get(stretch.getTiles().size() - 1)) + " (" + stretch.getHalfTicks() / 2.0 + ")"
				+ stretch.getCrossings().stream()
					.map(crossing -> crossing.getRow().getName() + " at " + written(crossing.getTakenAt()))
					.collect(Collectors.joining(", ", " [", "]")).replace(" []", ""))
			.collect(Collectors.toList());
		for (int part = route.getPartsAfterStretches().size() - 1; part >= 0; part--)
		{
			lines.add(route.getPartsAfterStretches().get(part), "the next part");
		}
		Route.BankStop stop = route.getStop();
		if (stop != null)
		{
			lines.add(stop.getAfterStretches(), "Bank: " + stop.getBank().getName() + " at " + written(stop.getTile()) + " (" + stop.halfTicks() / 2.0
				+ "), take " + stop.getWithdrawals().stream()
					.map(taken -> taken.getItem() + " x" + taken.getAmount() + (taken.getFrom() == Remembered.Storage.GROUP_STORAGE ? " (group storage)" : ""))
					.collect(Collectors.joining(", ")));
		}
		return String.join(", then ", lines);
	}

	private static String inWords(TheJudge.Route route)
	{
		return route.getLegs().isEmpty() ? "none, there already" : route.getLegs().stream()
			.map(leg -> (leg.getKind().equals(BANK) ? "Bank" : leg.getName() == null ? "Walk" : leg.getName()) + " to " + written(leg.getTo())
				+ " (" + leg.getHalfTicks() / 2.0 + ")")
			.collect(Collectors.joining(", then "))
			+ (route.getWithdrawn().isEmpty() ? "" : "; takes out " + route.getWithdrawn().stream()
				.map(taken -> String.valueOf(taken.getItem())).collect(Collectors.joining(", ")));
	}

	static String written(WorldPoint tile)
	{
		return tile.getX() + " " + tile.getY() + " " + tile.getPlane();
	}

	private static WorldPoint tile(String written)
	{
		String[] parts = written.split(" ");
		return new WorldPoint(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
	}

	/** The settings v2 is asked with: the bank used or not, and the spellbook changes the judge is asked with for the account. */
	@RequiredArgsConstructor
	private static final class SettingsOfV2 implements ClueHelperConfig
	{
		private final boolean bankUsed;
		SpellbookChanges spellbookChanges = SpellbookChanges.OFF;

		@Override
		public boolean useTheBank()
		{
			return bankUsed;
		}

		@Override
		public SpellbookChanges allowedSpellbookChanges()
		{
			return spellbookChanges;
		}
	}

	/** A teleport or a ride of either side. */
	@Value
	private static class Move
	{
		String name;
		WorldPoint landing;

		private String whatIsUsed()
		{
			return name.split(BEFORE_THE_DESTINATION)[0];
		}
	}

	/** A case with v2's route beside the judge's, in words: a run over every case keeps no routes. */
	@Value
	static class Compared
	{
		String account;
		String step;
		String start;
		/** {@link #WITH_THE_BANK}, or empty where no stop was allowed. */
		String which;
		String verdict;
		/**
		 * In half ticks, below 0 where v2 is quicker, a cape's spellbook change counted at its price on both sides. 0 where
		 * one side has no route, and where v2 cannot make the judge's.
		 */
		int slowerBy;
		/** v2's route with a stop at a bank allowed ranks behind its own without. */
		boolean slowerThanWithoutAStop;
		String onlyTheJudges;
		String onlyV2s;
		String routeOfTheJudge;
		String routeOfV2;

		boolean isADifference()
		{
			return isOfTheStep() || verdict.equals(ONLY_V2) || verdict.startsWith(SLOWER) || verdict.endsWith(ANOTHER_LIST);
		}

		boolean isOfTheStep()
		{
			return OF_THE_STEP.contains(verdict);
		}

		String written()
		{
			return String.join("\t", isADifference() ? "difference" : "listed", which + verdict, account, step, start, String.valueOf(slowerBy / 2.0),
				onlyTheJudges, onlyV2s, routeOfTheJudge, routeOfV2);
		}
	}

	/** One line of the file of cases. */
	@Value
	static class Case
	{
		String account;
		String step;
		WorldPoint start;
		TheJudge.Answer answer;

		String key()
		{
			return String.join("\t", account, step, JudgeComparison.written(start));
		}

		String written()
		{
			TheJudge.Route route = answer.getRoute();
			String legs = route == null ? "" : route.getLegs().stream()
				.map(leg -> String.join(WITHIN_A_LEG, leg.getKind(), leg.getName() == null ? "" : leg.getName(),
					JudgeComparison.written(leg.getFrom()), JudgeComparison.written(leg.getTo()), String.valueOf(leg.getHalfTicks())))
				.collect(Collectors.joining(BETWEEN_LEGS));
			return String.join("\t", account, step, JudgeComparison.written(start),
				route == null ? NO_ROUTE : String.valueOf(route.getHalfTicks()), route == null ? answer.getWhyNoRoute() : "", legs);
		}

		String writtenWithWhatIsWithdrawn()
		{
			TheJudge.Route route = answer.getRoute();
			String withdrawn = route == null ? "" : route.getWithdrawn().stream()
				.map(taken -> taken.getFrom() + " " + taken.getItem() + " " + taken.getQuantity())
				.collect(Collectors.joining(BETWEEN_WITHDRAWALS));
			return written() + "\t" + withdrawn;
		}

		static Case read(String line)
		{
			String[] cells = line.split("\t", -1);
			if (cells[3].equals(NO_ROUTE))
			{
				return new Case(cells[0], cells[1], tile(cells[2]), new TheJudge.Answer(null, cells[4]));
			}
			List<TheJudge.Leg> legs = cells[5].isEmpty() ? List.of() : Arrays.stream(cells[5].split(Pattern.quote(BETWEEN_LEGS)))
				.map(leg -> leg.split(Pattern.quote(WITHIN_A_LEG), -1))
				.map(leg -> new TheJudge.Leg(leg[0], leg[1].isEmpty() ? null : leg[1], tile(leg[2]), tile(leg[3]), Integer.parseInt(leg[4])))
				.collect(Collectors.toList());
			List<TheJudge.Withdrawal> withdrawn = cells.length < 7 || cells[6].isEmpty() ? List.of() : Arrays.stream(cells[6].split(BETWEEN_WITHDRAWALS))
				.map(taken -> taken.split(" "))
				.map(taken -> new TheJudge.Withdrawal(taken[0], Integer.parseInt(taken[1]), Integer.parseInt(taken[2])))
				.collect(Collectors.toList());
			return new Case(cells[0], cells[1], tile(cells[2]), new TheJudge.Answer(new TheJudge.Route(Integer.parseInt(cells[3]), legs, withdrawn), null));
		}
	}
}
