package com.cluehelper.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.MadeUpAccount;
import com.cluehelper.MockClue;
import com.cluehelper.TheJudge;
import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Area;
import com.cluehelper.model.Bank;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Step;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.travel.CollisionMap;
import com.cluehelper.travel.Course;
import com.cluehelper.travel.Flood;
import com.cluehelper.travel.OpenRows;
import com.cluehelper.travel.Transports;
import com.cluehelper.travel.UsableTransportsTest;
import com.cluehelper.travel.WalkCosts;
import com.cluehelper.travel.Walks;
import com.google.inject.Guice;
import java.io.InputStream;
import com.cluehelper.player.ClueKeys;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

/**
 * Sets v2's routes beside the judge's, for a spread of made-up accounts, steps and starts. The judge's answers are a
 * file of the recordings repository; its search runs only to write that file, with -DwriteTheJudgesRoutes=true.
 */
public class RoutesAgainstTheJudgeTest
{
	private static final ToIntFunction<Transport> NO_FEE = row -> 0;
	/** The judge's stop is priced as a stop at a bank that is not open yet: the judge never starts at an open bank. */
	private static final Bank THE_JUDGES_BANK = new Bank("the judge's bank", null, null, false);
	private final Routes routes = new Routes();
	private CollisionMap map;
	private List<Transport> ridesOfV2;
	private WorldPoint judgesBank;
	private OpenRows rowsToTheJudgesBank;
	private WalkCosts costsToTheJudgesBank;
	private static final Path CASES = TheJudge.JAR.resolveSibling(Path.of("..", "routes", "judge-routes.tsv")).normalize();
	private static final Path CASES_WITH_THE_BANK = CASES.resolveSibling("judge-routes-with-the-bank.tsv");
	private static final Path PAGE = Path.of("build", "pages", "routes-against-the-judge.html");
	/** The judge starts from level 37 for it, deeper than any teleport works, on open ground with no web or lava round it. */
	private static final WorldPoint DEEP_IN_THE_WILDERNESS = new WorldPoint(3320, 3800, 0);
	private static final List<WorldPoint> STARTS = List.of(
		new WorldPoint(3222, 3218, 0), new WorldPoint(2662, 3305, 0), new WorldPoint(1697, 3140, 0), DEEP_IN_THE_WILDERNESS);
	private static final int STEPS = 40;
	private static final String HEADING = "account\tstep\tstart\thalf ticks\twhy no route\tlegs";
	private static final String HEADING_WITH_THE_BANK = HEADING + "\twithdrawn";
	private static final String NO_ROUTE = "no route";
	/** Every difference that has been read and explained, in the tools repository. */
	private static final Path READ_DIFFERENCES = Path.of("..", "Clue-Helper-Tools", "hand", "judge-differences-routes.tsv");
	private static final Path FOUND_DIFFERENCES = Path.of("build", "judge-differences-routes.tsv");
	private static final String WALK = "WALK";
	private static final String TELEPORT = "TELEPORT";
	private static final String TELEPORT_AFTER_A_SWAP = "SWAP_TELEPORT";
	private static final String SPELLBOOK_CHANGE = "SPELLBOOK_CHANGE";
	private static final String WILDERNESS_EXIT = "WILDERNESS_EXIT";
	private static final String BANK = "BANK";
	private static final String WITH_THE_BANK = "with the bank: ";
	private static final String ONLY_THE_JUDGE = "only the judge has a route";
	private static final String ONLY_V2 = "only v2 has a route";
	private static final String NOT_A_MOVE_OF_V2 = "the judge's first move is none v2 can make";
	private static final String NOT_A_ROUTE_OF_V2 = "the judge's route through the bank is none v2 can make";
	private static final String ANOTHER_LIST = "the same route, another list";
	private static final String SLOWER = "slower";
	// The judge lands some teleports one to three tiles from where v2 does.
	private static final int TILES_BETWEEN_THE_TWO_LANDINGS = 3;
	// The judge has one tile for a part, at most this far from one of v2's spots.
	private static final int TILES_FROM_A_SPOT_THE_JUDGE_ENDS = 6;
	private static final String BETWEEN_LEGS = " >> ";
	private static final String WITHIN_A_LEG = " | ";
	private static final String BETWEEN_WITHDRAWALS = ", ";

	@Test
	public void writeTheJudgesRoutes() throws IOException
	{
		assumeTrue(Boolean.getBoolean("writeTheJudgesRoutes"));
		TheJudge judge = TheJudge.onThisPc().orElseThrow();
		String writtenBy = "Written by the plugin's test RoutesAgainstTheJudgeTest with -DwriteTheJudgesRoutes=true, from "
			+ TheJudge.JAR.getFileName() + ".";
		String aStart = "# A start is the tile nearest to the asked one that the judge can start a walk from. Times are the judge's own.";
		List<String> withWhatIsCarried = new ArrayList<>(List.of(
			"# The judge's route for each made-up account, step and start, with what the account carries and wears only:",
			"# no bank stop, nothing weighed for what a move uses up. An account on another spellbook than the standard one",
			"# may change spellbook, the others may not.",
			"# " + writtenBy, aStart, HEADING));
		List<String> withTheBank = new ArrayList<>(List.of(
			"# The judge's route for each made-up account, step and start, where it may also stop at a bank once and take",
			"# what the account has banked or in its group storage: the quicker of that and the route with what is carried",
			"# and worn. Nothing weighed for what a move uses up. An account on another spellbook than the standard one may",
			"# change spellbook, the others may not. A stop is a leg of the kind BANK, at the tile it is made on; the last",
			"# cell is what is taken there, each as where from, the item and how many.",
			"# " + writtenBy, aStart, HEADING_WITH_THE_BANK));
		for (MadeUpAccount account : MadeUpAccount.all())
		{
			for (Map.Entry<String, ClueScroll> step : stepsWithTheirClues().entrySet())
			{
				for (WorldPoint asked : STARTS)
				{
					WorldPoint start = judge.nearestStart(asked);
					withWhatIsCarried.add(new Case(account.getName(), step.getKey(), start, judge.route(account, step.getValue(), start)).written());
					withTheBank.add(new Case(account.getName(), step.getKey(), start, judge.routeWithTheBank(account, step.getValue(), start)).writtenWithWhatIsWithdrawn());
				}
			}
		}
		Files.createDirectories(CASES.getParent());
		Files.write(CASES, withWhatIsCarried);
		Files.write(CASES_WITH_THE_BANK, withTheBank);
	}

	@Test
	public void theJudgeHasAnAnswerForEveryCase() throws IOException
	{
		assumeTrue("Skipped: the judge's routes are not at " + CASES.toAbsolutePath(), Files.exists(CASES));
		List<Case> cases = readCases(CASES);
		Map<String, Long> startsAnswered = cases.stream()
			.collect(Collectors.groupingBy(aCase -> aCase.account + "\t" + aCase.step, Collectors.counting()));
		Map<String, Long> startsAsked = new HashMap<>();
		for (MadeUpAccount account : MadeUpAccount.all())
		{
			stepsWithTheirClues().keySet().forEach(step -> startsAsked.put(account.getName() + "\t" + step, (long) STARTS.size()));
		}
		assertEquals("every account and step has the judge's answer from every start", startsAsked, startsAnswered);
	}

	/**
	 * Plans every case with v2, with a stop at a bank and without, and sets each beside the judge's answer. A case passes
	 * when v2's route is as quick, on v2's own times, as the judge's route on those times: the judge's teleports as v2's
	 * rows, its stop as v2's stop for what those rows ask from the bank, and v2's own course between them. What a stop
	 * takes out for a crossing or a ride of the course is left out on both sides: the judge's route is priced over v2's
	 * course, whose rows the judge does not name. Another bank, other teleports and a stop only one side makes are
	 * listed and no failure. A slower route, a move of the judge that v2 cannot make and a route only one side has is a
	 * difference: it fails until it is a row of the hand table with its why. Where the judge says the account cannot do
	 * the step, v2 routes there all the same, and that is no difference.
	 */
	@Test
	public void differsFromTheJudgeOnlyWhereThatHasBeenRead() throws Exception
	{
		assumeTrue("Skipped: the judge's routes are not at " + CASES.toAbsolutePath(), Files.exists(CASES) && Files.exists(CASES_WITH_THE_BANK));
		try (InputStream file = BakedFile.class.getResourceAsStream("collision-map.bin"))
		{
			map = CollisionMap.read(file);
		}
		ridesOfV2 = new BakedFile(RuneLiteAPI.GSON).load("transports", Transport.class).stream()
			.filter(row -> row.getStart() != null)
			.collect(Collectors.toList());
		Map<String, Step> stepByKey = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.collect(Collectors.toMap(Step::getKey, step -> step));
		Map<String, MadeUpAccount> accountByName = MadeUpAccount.all().stream()
			.collect(Collectors.toMap(MadeUpAccount::getName, account -> account));
		Map<String, List<Case>> casesByStep = readCases(CASES).stream()
			.collect(Collectors.groupingBy(Case::getStep, LinkedHashMap::new, Collectors.toList()));
		Map<String, Case> withTheBankByCase = readCases(CASES_WITH_THE_BANK).stream().collect(Collectors.toMap(Case::key, aCase -> aCase));

		routes.walks = loadedWalks();
		routes.evaluator = new Evaluator();
		routes.transports = UsableTransportsTest.loadedTransports();
		SettingsOfV2 settings = new SettingsOfV2(true);
		routes.config = settings;
		Routes withoutTheBankUsed = new Routes();
		withoutTheBankUsed.walks = routes.walks;
		withoutTheBankUsed.evaluator = routes.evaluator;
		withoutTheBankUsed.transports = routes.transports;
		SettingsOfV2 settingsWithoutTheBank = new SettingsOfV2(false);
		withoutTheBankUsed.config = settingsWithoutTheBank;
		routes.deathCosts = RoutesTest.costingNothing();
		withoutTheBankUsed.deathCosts = routes.deathCosts;
		// What an account can use at a start, and what a route can begin with there, are the same whatever the step: the
		// judge never stops for a step's own items, so v2 is asked with none.
		Map<String, Routes.Question> judgedByAccountAndTile = new HashMap<>();
		Map<String, Routes.Question> withoutTheBankByAccountAndTile = new HashMap<>();
		Map<String, RouteSearch.Start> startByAccountAndTile = new HashMap<>();

		List<Compared> compared = new ArrayList<>();
		List<String> slowerWithTheBank = new ArrayList<>();
		casesByStep.forEach((key, casesOfTheStep) ->
		{
			Step step = stepByKey.get(key);
			for (Case aCase : casesOfTheStep)
			{
				PlayerState player = accountByName.get(aCase.account).playerStateAt(aCase.start);
				List<Area> places = routes.placesStillToDo(step, player);
				// What can be used on the way to a part before the last is judged only for a step that has one.
				String accountAndTile = aCase.account + written(aCase.start) + places.size();
				settings.spellbookChanges = TheJudge.spellbookChangesFor(accountByName.get(aCase.account));
				settingsWithoutTheBank.spellbookChanges = settings.spellbookChanges;
				Routes.Question judged = judgedByAccountAndTile.computeIfAbsent(accountAndTile, asked ->
					routes.questionOf(places, null, player));
				Routes.CanUse now = new Routes.Question(places, null, null, null, null, null, null, null).toThePlace(0, judged.getNow());
				RouteSearch.Start start = startByAccountAndTile.computeIfAbsent(accountAndTile, asked ->
					routes.startOf(aCase.start, now.getTeleports(), now.getToPutOn(), now.getRows()));
				Routes.Question judgedWithoutTheBank = withoutTheBankByAccountAndTile.computeIfAbsent(accountAndTile, asked ->
					withoutTheBankUsed.questionOf(places, null, player));
				Routes.Question withoutTheBank = new Routes.Question(places, aCase.start, judgedWithoutTheBank.getNow(),
					judgedWithoutTheBank.getAfterTheBank(), judgedWithoutTheBank.getSupplies(), Risk.NONE, ClueHelperConfig.SaveConsumables.OFF, ClueHelperConfig.AvoidWilderness.NEVER);
				Routes.Question withTheBank = new Routes.Question(places, aCase.start, judged.getNow(), judged.getAfterTheBank(), judged.getSupplies(),
					Risk.NONE, ClueHelperConfig.SaveConsumables.OFF, ClueHelperConfig.AvoidWilderness.NEVER);
				Route ofV2 = routes.answerTo(withoutTheBank, null).getRoute();
				Route ofV2WithTheBank = routes.answerTo(withTheBank, null).getRoute();
				if (ofV2 != null && (ofV2WithTheBank == null || ofV2WithTheBank.halfTicks() > ofV2.halfTicks()))
				{
					slowerWithTheBank.add(aCase.key());
				}
				compared.add(compared(aCase, "", withoutTheBank, start, ofV2));
				compared.add(compared(withTheBankByCase.get(aCase.key()), WITH_THE_BANK, withTheBank, start, ofV2WithTheBank));
			}
		});
		Files.createDirectories(PAGE.getParent());
		Files.write(PAGE, List.of(pageOf(compared)));
		Set<String> found = compared.stream()
			.filter(Compared::isADifference)
			.map(one -> String.join("\t", one.aCase.account, one.aCase.step, written(one.aCase.start), one.verdict))
			.collect(Collectors.toCollection(TreeSet::new));
		Files.write(FOUND_DIFFERENCES, found);

		assertEquals("Cases where v2's route with a stop at a bank is slower than its route without", List.of(), slowerWithTheBank);
		Set<String> notRead = new TreeSet<>(found);
		notRead.removeAll(readDifferences());
		assertEquals("Differences with the judge's routes that are not in " + READ_DIFFERENCES + "; every one found is in "
			+ FOUND_DIFFERENCES.toAbsolutePath() + " and on " + PAGE.toAbsolutePath(), "", String.join("\n", notRead));
	}

	/** The settings v2 is asked with: the bank used or not, and the spellbook changes the judge is asked with for the account. */
	@RequiredArgsConstructor
	private static final class SettingsOfV2 implements ClueHelperConfig
	{
		private final boolean bankUsed;
		private SpellbookChanges spellbookChanges = SpellbookChanges.OFF;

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

	private static Walks loadedWalks() throws InterruptedException
	{
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
		Walks walks = Guice.createInjector(binder -> binder.bind(ScheduledExecutorService.class).toInstance(executor))
			.getInstance(Walks.class);
		walks.load();
		executor.shutdown();
		executor.awaitTermination(1, TimeUnit.MINUTES);
		return walks;
	}

	private Compared compared(Case aCase, String which, Routes.Question asked, RouteSearch.Start start, Route ofV2)
	{
		TheJudge.Route ofTheJudge = aCase.answer.getRoute();
		if (ofTheJudge == null || ofV2 == null)
		{
			String verdict = ofTheJudge != null ? ONLY_THE_JUDGE
				: ofV2 == null ? "neither has a route"
				: aCase.answer.getWhyNoRoute().isEmpty() ? ONLY_V2 : "only v2: the judge says the step cannot be done";
			return new Compared(aCase, ofV2, which + verdict, OptionalInt.empty());
		}
		OptionalInt onV2sTimes = onV2sTimes(ofTheJudge, asked, start);
		if (onV2sTimes.isEmpty())
		{
			return new Compared(aCase, ofV2, which + (stopOf(ofTheJudge).isPresent() ? NOT_A_ROUTE_OF_V2 : NOT_A_MOVE_OF_V2), onV2sTimes);
		}
		int halfTicksOfV2 = halfTicksLessWhatTheCourseAsksFromTheBank(ofV2, asked);
		String speed = halfTicksOfV2 > onV2sTimes.getAsInt() ? SLOWER : halfTicksOfV2 < onV2sTimes.getAsInt() ? "quicker" : "as quick";
		return new Compared(aCase, ofV2, which + speed + ", " + whatDiffers(ofTheJudge, ofV2), onV2sTimes);
	}

	private static int halfTicksLessWhatTheCourseAsksFromTheBank(Route ofV2, Routes.Question asked)
	{
		Route.BankStop stop = ofV2.getStop();
		if (stop == null)
		{
			return ofV2.halfTicks();
		}
		Set<Integer> takenForTheTeleports = ofV2.rowsAfterTheStop().stream()
			.filter(row -> row.getStart() == null)
			.flatMap(row -> asked.getAfterTheBank().getToTake().getOrDefault(row, Map.of()).keySet().stream())
			.collect(Collectors.toSet());
		return ofV2.halfTicks() - stop.halfTicks() + Route.BankStop.halfTicksToTake(stop.getBank(), takenForTheTeleports);
	}

	/**
	 * The judge's route on v2's times: before its stop, after it and past the place of each part, the teleports it takes
	 * at once as v2's rows and v2's own course from where they land; its stop as v2's stop for what those rows ask from
	 * the bank, which can be other items than the judge takes out. Empty where v2 has no such teleport or no course.
	 */
	private OptionalInt onV2sTimes(TheJudge.Route ofTheJudge, Routes.Question asked, RouteSearch.Start start)
	{
		// The judge's change by a cape is a leg of its own, made where the player stands: in v2 it is part of the teleport after it.
		List<TheJudge.Leg> legs = ofTheJudge.getLegs().stream()
			.filter(leg -> !leg.getKind().equals(SPELLBOOK_CHANGE))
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
			Optional<RouteSearch.FirstMove> way = wayToBegin(legs.subList(firstLeg, isTheStop ? leg : leg + 1), RouteSearch.firstMoves(from, costs, NO_FEE),
				one -> one.getHalfTicks() + (afterTheStop ? halfTicksToTake(toTake, one.teleports()) : 0));
			if (way.isEmpty())
			{
				return OptionalInt.empty();
			}
			halfTicks += way.get().getHalfTicks();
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
			.filter(leg -> place.getRectangles().stream().flatMap(Area.Rectangle::tiles).anyMatch(spot ->
				spot.getPlane() == legs.get(leg).getTo().getPlane() && spot.distanceTo2D(legs.get(leg).getTo()) <= TILES_FROM_A_SPOT_THE_JUDGE_ENDS))
			.max()
			.orElseThrow();
	}

	/**
	 * v2's way to begin that the judge's legs begin with, its course to the end included: the two teleports
	 * the judge takes one after the other, else its first, else on foot where its first move is one it walked to or
	 * a ride of v2's catalog, which v2 has on its course. Empty where the judge begins with a teleport v2 does not have.
	 */
	private Optional<RouteSearch.FirstMove> wayToBegin(List<TheJudge.Leg> legs, List<RouteSearch.FirstMove> waysOfV2,
		ToIntFunction<RouteSearch.FirstMove> halfTicksOf)
	{
		List<TheJudge.Leg> moves = legs.stream().filter(RoutesAgainstTheJudgeTest::isATeleport).collect(Collectors.toList());
		if (!moves.isEmpty())
		{
			TheJudge.Leg first = moves.get(0);
			boolean thenAnother = moves.size() > 1 && legs.indexOf(moves.get(1)) == legs.indexOf(first) + 1;
			Optional<RouteSearch.FirstMove> byBoth = !thenAnother ? Optional.empty() : waysOfV2.stream()
				.filter(way -> way.getTeleportBefore() != null && isNear(way.getLanding(), moves.get(1).getTo())
					&& isNear(way.getTeleportBefore().getTransport().getLanding().aTile(), first.getTo()))
				.min(Comparator.comparingInt(halfTicksOf));
			Optional<RouteSearch.FirstMove> byTheFirst = waysOfV2.stream()
				.filter(way -> way.getTeleport() != null && way.getTeleportBefore() == null && isNear(way.getLanding(), first.getTo()))
				.min(Comparator.comparingInt(halfTicksOf));
			boolean takenAtOnce = legs.subList(0, legs.indexOf(first)).stream().allMatch(leg -> leg.getKind().equals(WILDERNESS_EXIT)
				|| leg.getKind().equals(WALK) && legs.get(legs.indexOf(leg) + 1).getKind().equals(WILDERNESS_EXIT));
			boolean isARideOfV2 = ridesOfV2.stream().anyMatch(ride -> isNear(ride.getLanding().aTile(), first.getTo()));
			if (byBoth.isPresent() || byTheFirst.isPresent() || takenAtOnce && !isARideOfV2)
			{
				return byBoth.isPresent() ? byBoth : byTheFirst;
			}
		}
		return waysOfV2.stream().filter(way -> way.getTeleport() == null).findFirst();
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
		Iterator<TheJudge.Leg> movesOfTheJudge = ofTheJudge.getLegs().stream().filter(RoutesAgainstTheJudgeTest::isATeleport).iterator();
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
		return stopOfV2 == null || holdsWhatTheJudgeWithdraws(stopOfV2, ofTheJudge) ? "the same route" : ANOTHER_LIST;
	}

	/** Whether v2's list takes out every kind of item the judge does, at least as many of each. */
	private static boolean holdsWhatTheJudgeWithdraws(Route.BankStop stopOfV2, TheJudge.Route ofTheJudge)
	{
		Map<Integer, Integer> ofV2 = stopOfV2.getWithdrawals().stream()
			.collect(Collectors.toMap(Route.Withdrawal::getItem, Route.Withdrawal::getAmount, Integer::sum));
		return ofTheJudge.getWithdrawn().stream().allMatch(taken -> ofV2.getOrDefault(taken.getItem(), 0) >= taken.getQuantity());
	}

	private static boolean isNear(WorldPoint landing, WorldPoint landingOfTheJudge)
	{
		return landing.getPlane() == landingOfTheJudge.getPlane() && landing.distanceTo2D(landingOfTheJudge) <= TILES_BETWEEN_THE_TWO_LANDINGS;
	}

	private static List<Case> readCases(Path file) throws IOException
	{
		return Files.readAllLines(file).stream()
			.filter(line -> !line.startsWith("#") && !line.startsWith(HEADING))
			.map(Case::read)
			.collect(Collectors.toList());
	}

	/** The first four cells of each row: the account, the step, the start and the difference. The fifth says why. */
	private static Set<String> readDifferences() throws IOException
	{
		return Files.readAllLines(READ_DIFFERENCES).stream()
			.filter(line -> !line.startsWith("#") && !line.startsWith("account\t"))
			.map(line -> String.join("\t", Arrays.copyOf(line.split("\t", -1), 4)))
			.collect(Collectors.toSet());
	}

	/**
	 * A spread of the baked steps with a tile and a clue of the Clue Scroll plugin, and every step that asks a monster's
	 * key or a kill, each with that clue. A kill's step has an area and no tile, but for one.
	 */
	private static Map<String, ClueScroll> stepsWithTheirClues()
	{
		Map<String, Step> stepByKey = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.collect(Collectors.toMap(Step::getKey, step -> step));
		Map<String, ClueScroll> clueByKey = new TreeMap<>();
		for (ClueScroll clue : MockClue.everyEntry())
		{
			ClueKeys.keyOf(clue, stepByKey::containsKey)
				.filter(key -> stepByKey.get(key).getKind() != Step.Kind.HOT_COLD)
				.ifPresent(key -> clueByKey.putIfAbsent(key, clue));
		}
		List<String> keys = clueByKey.keySet().stream().filter(key -> stepByKey.get(key).getTile() != null).collect(Collectors.toList());
		Map<String, ClueScroll> spread = new LinkedHashMap<>();
		IntStream.range(0, STEPS)
			.mapToObj(step -> keys.get(step * keys.size() / STEPS))
			.forEach(key -> spread.put(key, clueByKey.get(key)));
		clueByKey.forEach((key, clue) ->
		{
			Step step = stepByKey.get(key);
			if (step.getParts() != null || step.getTile() == null && step.getArea() != null)
			{
				spread.put(key, clue);
			}
		});
		return spread;
	}

	private static String pageOf(List<Compared> compared)
	{
		Map<String, Step.Kind> kindByStep = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.collect(Collectors.toMap(Step::getKey, Step::getKind));
		List<Compared> whatToReadFirst = compared.stream()
			.sorted(Comparator.comparing((Compared one) -> !one.isADifference()).thenComparing(one -> one.verdict.endsWith("the same route")))
			.collect(Collectors.toList());
		Map<String, Long> countByVerdict = compared.stream()
			.collect(Collectors.groupingBy(one -> one.verdict, TreeMap::new, Collectors.counting()));
		StringBuilder page = new StringBuilder("<!doctype html><meta charset=\"utf-8\"><title>Routes against the judge</title>"
			+ "<style>body{font:14px system-ui;margin:24px;background:#1e1e1e;color:#fff}table{border-collapse:collapse}"
			+ "td,th{border:1px solid #5a5a5a;padding:4px 8px;text-align:left;vertical-align:top}th{color:#dc8a00}"
			+ ".none{color:#ff6b6b}</style><h1>Routes against the judge</h1>");
		page.append("<p>").append(compared.size()).append(" cases: ").append(escaped(countByVerdict.toString()))
			.append(". Every case is asked twice: with what is carried and worn, and with a stop at a bank allowed. The differences come "
				+ "first, then the cases with another route. A verdict says how quick v2's route is beside the judge's on v2's times: the "
				+ "judge's teleports as v2's rows, its stop as v2's stop for what those rows ask from the bank, v2's own course between, and "
				+ "nothing counted on either side for what the course's own rows ask from the bank. Times are in ticks.</p>")
			.append("<table><tr><th>Account</th><th>Step</th><th>Start</th><th>Verdict</th><th>Judge, its own ticks</th><th>Judge's route</th>"
				+ "<th>Judge's route on v2's times</th><th>v2, ticks</th><th>v2's route</th></tr>");
		for (Compared one : whatToReadFirst)
		{
			TheJudge.Route ofTheJudge = one.aCase.answer.getRoute();
			page.append("<tr><td>").append(escaped(one.aCase.account)).append("</td><td>").append(escaped(kindByStep.get(one.aCase.step) + " " + one.aCase.step))
				.append("</td><td>").append(written(one.aCase.start)).append("</td><td").append(one.isADifference() ? " class=\"none\">" : ">")
				.append(escaped(one.verdict)).append("</td>")
				.append(ofTheJudge == null
					? "<td class=\"none\">" + NO_ROUTE + "</td><td class=\"none\">" + escaped(one.aCase.answer.getWhyNoRoute()) + "</td>"
					: "<td>" + (ofTheJudge.getHalfTicks() + 1) / 2 + "</td><td>" + escaped(inWords(ofTheJudge)) + "</td>")
				.append("<td>").append(one.judgeOnV2sTimes.isPresent() ? String.valueOf((one.judgeOnV2sTimes.getAsInt() + 1) / 2) : "").append("</td>")
				.append(one.ofV2 == null
					? "<td class=\"none\">" + NO_ROUTE + "</td><td></td>"
					: "<td>" + one.ofV2.ticks() + "</td><td>" + escaped(inWords(one.ofV2)) + "</td>")
				.append("</tr>");
		}
		return page.append("</table>").toString();
	}

	private static String inWords(Route route)
	{
		List<String> lines = route.getStretches().stream()
			.map(stretch -> (stretch.getMove() == null ? "Walk" : stretch.getMove().getName()
					+ (stretch.getMove().getDestination() == null ? "" : ": " + stretch.getMove().getDestination()))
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
		return route.getLegs().stream()
			.map(leg -> (leg.getKind().equals(BANK) ? "Bank" : leg.getName() == null ? "Walk" : leg.getName()) + " to " + written(leg.getTo())
				+ " (" + leg.getHalfTicks() / 2.0 + ")")
			.collect(Collectors.joining(", then "))
			+ (route.getWithdrawn().isEmpty() ? "" : "; takes out " + route.getWithdrawn().stream()
				.map(taken -> String.valueOf(taken.getItem())).collect(Collectors.joining(", ")));
	}

	private static String escaped(String text)
	{
		return text.replace("&", "&amp;").replace("<", "&lt;");
	}

	private static String written(WorldPoint tile)
	{
		return tile.getX() + " " + tile.getY() + " " + tile.getPlane();
	}

	private static WorldPoint tile(String written)
	{
		String[] parts = written.split(" ");
		return new WorldPoint(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
	}

	/** A case with v2's route beside the judge's. */
	@Value
	private static class Compared
	{
		Case aCase;
		/** Null where v2 has no route. */
		Route ofV2;
		String verdict;
		/** Empty where one side has no route, and where v2 cannot make the judge's. */
		OptionalInt judgeOnV2sTimes;

		private boolean isADifference()
		{
			String ofEitherAsking = verdict.replace(WITH_THE_BANK, "");
			return Set.of(ONLY_THE_JUDGE, ONLY_V2, NOT_A_MOVE_OF_V2, NOT_A_ROUTE_OF_V2).contains(ofEitherAsking) || ofEitherAsking.startsWith(SLOWER)
				|| ofEitherAsking.endsWith(ANOTHER_LIST);
		}
	}

	/** One line of the file of cases. */
	@Value
	private static class Case
	{
		String account;
		String step;
		WorldPoint start;
		TheJudge.Answer answer;

		private String key()
		{
			return String.join("\t", account, step, RoutesAgainstTheJudgeTest.written(start));
		}

		private String written()
		{
			TheJudge.Route route = answer.getRoute();
			String legs = route == null ? "" : route.getLegs().stream()
				.map(leg -> String.join(WITHIN_A_LEG, leg.getKind(), leg.getName() == null ? "" : leg.getName(),
					RoutesAgainstTheJudgeTest.written(leg.getFrom()), RoutesAgainstTheJudgeTest.written(leg.getTo()), String.valueOf(leg.getHalfTicks())))
				.collect(Collectors.joining(BETWEEN_LEGS));
			return String.join("\t", account, step, RoutesAgainstTheJudgeTest.written(start),
				route == null ? NO_ROUTE : String.valueOf(route.getHalfTicks()), route == null ? answer.getWhyNoRoute() : "", legs);
		}

		private String writtenWithWhatIsWithdrawn()
		{
			TheJudge.Route route = answer.getRoute();
			String withdrawn = route == null ? "" : route.getWithdrawn().stream()
				.map(taken -> taken.getFrom() + " " + taken.getItem() + " " + taken.getQuantity())
				.collect(Collectors.joining(BETWEEN_WITHDRAWALS));
			return written() + "\t" + withdrawn;
		}

		private static Case read(String line)
		{
			String[] cells = line.split("\t", -1);
			if (cells[3].equals(NO_ROUTE))
			{
				return new Case(cells[0], cells[1], tile(cells[2]), new TheJudge.Answer(null, cells[4]));
			}
			List<TheJudge.Leg> legs = Arrays.stream(cells[5].split(java.util.regex.Pattern.quote(BETWEEN_LEGS)))
				.map(leg -> leg.split(java.util.regex.Pattern.quote(WITHIN_A_LEG), -1))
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
