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
import com.cluehelper.model.Step;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import com.cluehelper.travel.CollisionMap;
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
	private static final Path CASES = TheJudge.JAR.resolveSibling(Path.of("..", "routes", "judge-routes.tsv")).normalize();
	private static final Path PAGE = Path.of("build", "pages", "routes-against-the-judge.html");
	/** The judge starts from level 37 for it, deeper than any teleport works, on open ground with no web or lava round it. */
	private static final WorldPoint DEEP_IN_THE_WILDERNESS = new WorldPoint(3320, 3800, 0);
	private static final List<WorldPoint> STARTS = List.of(
		new WorldPoint(3222, 3218, 0), new WorldPoint(2662, 3305, 0), new WorldPoint(1697, 3140, 0), DEEP_IN_THE_WILDERNESS);
	private static final int STEPS = 40;
	private static final String HEADING = "account\tstep\tstart\thalf ticks\twhy no route\tlegs";
	private static final String NO_ROUTE = "no route";
	/** Every difference that has been read and explained, in the tools repository. */
	private static final Path READ_DIFFERENCES = Path.of("..", "Clue-Helper-Tools", "hand", "judge-differences-routes.tsv");
	private static final Path FOUND_DIFFERENCES = Path.of("build", "judge-differences-routes.tsv");
	private static final String WALK = "WALK";
	private static final String ONLY_THE_JUDGE = "only the judge has a route";
	private static final String ONLY_V2 = "only v2 has a route";
	private static final String NOT_A_MOVE_OF_V2 = "the judge's first move is none v2 can make";
	private static final String ANOTHER_FIRST_MOVE = "another first move";
	// The judge lands some teleports one to three tiles from where v2 does.
	private static final int TILES_BETWEEN_THE_TWO_LANDINGS = 3;
	private static final String BETWEEN_LEGS = " >> ";
	private static final String WITHIN_A_LEG = " | ";

	@Test
	public void writeTheJudgesRoutes() throws IOException
	{
		assumeTrue(Boolean.getBoolean("writeTheJudgesRoutes"));
		TheJudge judge = TheJudge.onThisPc().orElseThrow();
		List<String> lines = new ArrayList<>(List.of(
			"# The judge's route for each made-up account, step and start, with what the account carries and wears only:",
			"# no bank stop, no change of book, nothing weighed for what a move uses up. Written by the plugin's test",
			"# RoutesAgainstTheJudgeTest with -DwriteTheJudgesRoutes=true, from " + TheJudge.JAR.getFileName() + ".",
			"# A start is the tile nearest to the asked one that the judge can start a walk from. Times are the judge's own.",
			HEADING));
		for (MadeUpAccount account : MadeUpAccount.all())
		{
			for (Map.Entry<String, ClueScroll> step : stepsWithTheirClues().entrySet())
			{
				for (WorldPoint asked : STARTS)
				{
					WorldPoint start = judge.nearestStart(asked);
					TheJudge.Answer answer = judge.route(account, step.getValue(), start);
					lines.add(new Case(account.getName(), step.getKey(), start, answer).written());
				}
			}
		}
		Files.createDirectories(CASES.getParent());
		Files.write(CASES, lines);
	}

	@Test
	public void theJudgeHasAnAnswerForEveryCase() throws IOException
	{
		assumeTrue("Skipped: the judge's routes are not at " + CASES.toAbsolutePath(), Files.exists(CASES));
		List<Case> cases = readCases();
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
	 * Plans every case with v2 and sets it beside the judge's answer. A case passes when v2's route is as quick, on
	 * v2's own times, as the judge's first move followed by v2's course; that it takes another first move is listed and
	 * no failure. A route only one side has, and a move of the judge that v2 cannot make, is a difference: it fails
	 * until it is a row of the hand table with its why. Where the judge says the account cannot do the step, v2 routes
	 * there all the same, and that is no difference.
	 */
	@Test
	public void differsFromTheJudgeOnlyWhereThatHasBeenRead() throws Exception
	{
		assumeTrue("Skipped: the judge's routes are not at " + CASES.toAbsolutePath(), Files.exists(CASES));
		Transports transports = UsableTransportsTest.loadedTransports();
		CollisionMap map;
		try (InputStream file = BakedFile.class.getResourceAsStream("collision-map.bin"))
		{
			map = CollisionMap.read(file);
		}
		Map<String, Step> stepByKey = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.collect(Collectors.toMap(Step::getKey, step -> step));
		Map<String, MadeUpAccount> accountByName = MadeUpAccount.all().stream()
			.collect(Collectors.toMap(MadeUpAccount::getName, account -> account));
		Map<String, List<Case>> casesByStep = readCases().stream()
			.collect(Collectors.groupingBy(Case::getStep, LinkedHashMap::new, Collectors.toList()));

		Routes routes = new Routes();
		routes.walks = loadedWalks();
		routes.evaluator = new Evaluator();
		// What a route can begin with is the same for an account at a start whatever the step.
		Map<String, RouteSearch.Start> startByAccountAndTile = new HashMap<>();

		List<Compared> compared = new ArrayList<>();
		List<String> searchedAgain = new ArrayList<>();
		casesByStep.forEach((key, casesOfTheStep) ->
		{
			// One flood for the players whose rows have the same answers, and none kept beyond its step.
			Map<OpenRows, WalkCosts> floods = new HashMap<>();
			for (Case aCase : casesOfTheStep)
			{
				PlayerState player = accountByName.get(aCase.account).playerStateAt(aCase.start);
				OpenRows rows = transports.openRows(player);
				WalkCosts costs = floods.computeIfAbsent(rows, open -> new Flood(map, open).to(areaOf(stepByKey.get(key))));
				RouteSearch.Start start = startByAccountAndTile.computeIfAbsent(aCase.account + written(aCase.start), asked ->
					routes.startOf(aCase.start, teleportsOnThePlayersBook(transports, player), transports.toPutOn(player), rows));
				Supplies supplies = new Supplies(player);
				Optional<Route> quickest = RouteSearch.quickest(start, costs, NO_FEE, null);
				// The plugin's own search, with its floods, only where the quickest route spends what the account lacks.
				Optional<Route> paid = quickest.filter(route -> supplies.firstUnpaid(route).isEmpty())
					.or(() -> quickest.map(unpaid -> routes.answerTo(new Routes.Question(areaOf(stepByKey.get(key)), aCase.start,
						start.getTeleports(), start.getToPutOn(), rows, supplies, ClueHelperConfig.SaveConsumables.OFF), null).getRoute()));
				if (!paid.equals(quickest))
				{
					searchedAgain.add(aCase.account + " " + key + " " + written(aCase.start));
				}
				compared.add(compared(aCase, start, costs, paid));
			}
		});
		System.out.println(searchedAgain.size() + " cases whose quickest route could not be paid: " + searchedAgain);
		Files.createDirectories(PAGE.getParent());
		Files.write(PAGE, List.of(pageOf(compared)));
		Set<String> found = compared.stream()
			.filter(Compared::isADifference)
			.map(one -> String.join("\t", one.aCase.account, one.aCase.step, written(one.aCase.start), one.verdict))
			.collect(Collectors.toCollection(TreeSet::new));
		Files.write(FOUND_DIFFERENCES, found);

		Set<String> notRead = new TreeSet<>(found);
		notRead.removeAll(readDifferences());
		assertEquals("Differences with the judge's routes that are not in " + READ_DIFFERENCES + "; every one found is in "
			+ FOUND_DIFFERENCES.toAbsolutePath() + " and on " + PAGE.toAbsolutePath(), "", String.join("\n", notRead));
	}

	private static List<Transports.Usable> teleportsOnThePlayersBook(Transports transports, PlayerState player)
	{
		return transports.usable(player).stream()
			.filter(usable -> usable.isOnPlayersSpellbook() && usable.getTransport().getStart() == null)
			.collect(Collectors.toList());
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

	private static Compared compared(Case aCase, RouteSearch.Start start, WalkCosts costs, Optional<Route> ofV2)
	{
		TheJudge.Route ofTheJudge = aCase.answer.getRoute();
		if (ofTheJudge == null || ofV2.isEmpty())
		{
			String verdict = ofTheJudge != null ? ONLY_THE_JUDGE
				: ofV2.isEmpty() ? "neither has a route"
				: aCase.answer.getWhyNoRoute().isEmpty() ? ONLY_V2 : "only v2: the judge says the step cannot be done";
			return new Compared(aCase, ofV2.orElse(null), verdict);
		}
		List<TheJudge.Leg> movesOfTheJudge = ofTheJudge.getLegs().stream()
			.filter(leg -> !leg.getKind().equals(WALK))
			.collect(Collectors.toList());
		if (movesOfTheJudge.size() > 1)
		{
			return new Compared(aCase, ofV2.get(), "not compared: the judge takes " + movesOfTheJudge.size() + " moves");
		}
		Transport firstOfV2 = ofV2.get().getStretches().isEmpty() ? null : ofV2.get().getStretches().get(0).getMove();
		boolean v2BeginsWithATeleport = firstOfV2 != null && firstOfV2.getStart() == null;
		boolean theJudgeBeginsWithATeleport = !movesOfTheJudge.isEmpty() && movesOfTheJudge.get(0) == ofTheJudge.getLegs().get(0);
		if (!theJudgeBeginsWithATeleport)
		{
			return new Compared(aCase, ofV2.get(), v2BeginsWithATeleport ? ANOTHER_FIRST_MOVE : "same first move");
		}
		WorldPoint landingOfTheJudge = movesOfTheJudge.get(0).getTo();
		boolean v2CanMakeIt = RouteSearch.firstMoves(start, costs, NO_FEE).stream()
			.anyMatch(first -> first.getTeleport() != null && first.getTeleportBefore() == null && isNear(first.getLanding(), landingOfTheJudge));
		boolean v2MakesIt = v2BeginsWithATeleport && isNear(ofV2.get().getStretches().get(0).getTiles().get(1), landingOfTheJudge);
		return new Compared(aCase, ofV2.get(), v2MakesIt ? "same first move" : v2CanMakeIt ? ANOTHER_FIRST_MOVE : NOT_A_MOVE_OF_V2);
	}

	private static boolean isNear(WorldPoint landing, WorldPoint landingOfTheJudge)
	{
		return landing.getPlane() == landingOfTheJudge.getPlane() && landing.distanceTo2D(landingOfTheJudge) <= TILES_BETWEEN_THE_TWO_LANDINGS;
	}

	private static List<Case> readCases() throws IOException
	{
		return Files.readAllLines(CASES).stream()
			.filter(line -> !line.startsWith("#") && !line.equals(HEADING))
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

	/** A spread of the baked steps that have a place and a clue of the Clue Scroll plugin, each with that clue. */
	private static Map<String, ClueScroll> stepsWithTheirClues()
	{
		Map<String, Step> stepByKey = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.collect(Collectors.toMap(Step::getKey, step -> step));
		Map<String, ClueScroll> clueByKey = new TreeMap<>();
		for (ClueScroll clue : MockClue.everyEntry())
		{
			ClueKeys.keyOf(clue, stepByKey::containsKey)
				.filter(key -> hasOnePlace(stepByKey.get(key)))
				.ifPresent(key -> clueByKey.putIfAbsent(key, clue));
		}
		List<String> keys = new ArrayList<>(clueByKey.keySet());
		Map<String, ClueScroll> spread = new LinkedHashMap<>();
		IntStream.range(0, STEPS)
			.mapToObj(step -> keys.get(step * keys.size() / STEPS))
			.forEach(key -> spread.put(key, clueByKey.get(key)));
		return spread;
	}

	/** Where a step counts: its area, or its one tile as an area. */
	private static Area areaOf(Step step)
	{
		WorldPoint tile = step.getTile();
		return step.getArea() != null ? step.getArea()
			: new Area(List.of(new Area.Rectangle(tile.getX(), tile.getY(), tile.getX(), tile.getY(), tile.getPlane())));
	}

	private static boolean hasOnePlace(Step step)
	{
		return step.getKind() != Step.Kind.HOT_COLD && (step.getArea() != null || step.getTile() != null);
	}

	private static String pageOf(List<Compared> compared)
	{
		Map<String, Step.Kind> kindByStep = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.collect(Collectors.toMap(Step::getKey, Step::getKind));
		List<Compared> whatToReadFirst = compared.stream()
			.sorted(Comparator.comparing((Compared one) -> !one.isADifference()).thenComparing(one -> !one.verdict.equals(ANOTHER_FIRST_MOVE)))
			.collect(Collectors.toList());
		Map<String, Long> countByVerdict = compared.stream()
			.collect(Collectors.groupingBy(one -> one.verdict.replaceAll("takes \\d+", "takes several"), TreeMap::new, Collectors.counting()));
		StringBuilder page = new StringBuilder("<!doctype html><meta charset=\"utf-8\"><title>Routes against the judge</title>"
			+ "<style>body{font:14px system-ui;margin:24px;background:#1e1e1e;color:#fff}table{border-collapse:collapse}"
			+ "td,th{border:1px solid #5a5a5a;padding:4px 8px;text-align:left;vertical-align:top}th{color:#dc8a00}"
			+ ".none{color:#ff6b6b}</style><h1>Routes against the judge</h1>");
		page.append("<p>").append(compared.size()).append(" cases: ").append(escaped(countByVerdict.toString()))
			.append(". The differences come first, then the cases with another first move. Times are each side's own, in ticks.</p>")
			.append("<table><tr><th>Account</th><th>Step</th><th>Start</th><th>Verdict</th><th>Judge, ticks</th><th>Judge's route</th>"
				+ "<th>v2, ticks</th><th>v2's route</th></tr>");
		for (Compared one : whatToReadFirst)
		{
			TheJudge.Route ofTheJudge = one.aCase.answer.getRoute();
			page.append("<tr><td>").append(escaped(one.aCase.account)).append("</td><td>").append(escaped(kindByStep.get(one.aCase.step) + " " + one.aCase.step))
				.append("</td><td>").append(written(one.aCase.start)).append("</td><td").append(one.isADifference() ? " class=\"none\">" : ">")
				.append(escaped(one.verdict)).append("</td>")
				.append(ofTheJudge == null
					? "<td class=\"none\">" + NO_ROUTE + "</td><td class=\"none\">" + escaped(one.aCase.answer.getWhyNoRoute()) + "</td>"
					: "<td>" + (ofTheJudge.getHalfTicks() + 1) / 2 + "</td><td>" + escaped(inWords(ofTheJudge)) + "</td>")
				.append(one.ofV2 == null
					? "<td class=\"none\">" + NO_ROUTE + "</td><td></td>"
					: "<td>" + one.ofV2.ticks() + "</td><td>" + escaped(inWords(one.ofV2)) + "</td>")
				.append("</tr>");
		}
		return page.append("</table>").toString();
	}

	private static String inWords(Route route)
	{
		return route.getStretches().stream()
			.map(stretch -> (stretch.getMove() == null ? "Walk" : stretch.getMove().getName()
					+ (stretch.getMove().getDestination() == null ? "" : ": " + stretch.getMove().getDestination()))
				+ " to " + written(stretch.getTiles().get(stretch.getTiles().size() - 1)) + " (" + stretch.getHalfTicks() / 2.0 + ")"
				+ stretch.getCrossings().stream()
					.map(crossing -> crossing.getRow().getName() + " at " + written(crossing.getTakenAt()))
					.collect(Collectors.joining(", ", " [", "]")).replace(" []", ""))
			.collect(Collectors.joining(", then "));
	}

	private static String inWords(TheJudge.Route route)
	{
		return route.getLegs().stream()
			.map(leg -> (leg.getName() == null ? "Walk" : leg.getName()) + " to " + written(leg.getTo()) + " (" + leg.getHalfTicks() / 2.0 + ")")
			.collect(Collectors.joining(", then "));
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

		private boolean isADifference()
		{
			return verdict.equals(ONLY_THE_JUDGE) || verdict.equals(ONLY_V2) || verdict.equals(NOT_A_MOVE_OF_V2);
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
			return new Case(cells[0], cells[1], tile(cells[2]), new TheJudge.Answer(new TheJudge.Route(Integer.parseInt(cells[3]), legs), null));
		}
	}
}
