package com.cluehelper.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

import com.cluehelper.MadeUpAccount;
import com.cluehelper.MockClue;
import com.cluehelper.TheJudge;
import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Step;
import com.cluehelper.player.ClueKeys;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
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
	private static final Path CASES = TheJudge.JAR.resolveSibling(Path.of("..", "routes", "judge-routes.tsv")).normalize();
	private static final Path PAGE = Path.of("build", "pages", "routes-against-the-judge.html");
	private static final List<WorldPoint> STARTS = List.of(
		new WorldPoint(3222, 3218, 0), new WorldPoint(2662, 3305, 0), new WorldPoint(1697, 3140, 0));
	private static final int STEPS = 40;
	private static final String HEADING = "account\tstep\tstart\thalf ticks\twhy no route\tlegs";
	private static final String NO_ROUTE = "no route";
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
		List<Case> cases = Files.readAllLines(CASES).stream()
			.filter(line -> !line.startsWith("#") && !line.equals(HEADING))
			.map(Case::read)
			.collect(Collectors.toList());
		Files.createDirectories(PAGE.getParent());
		Files.write(PAGE, List.of(pageOf(cases)));

		Map<String, Long> startsAnswered = cases.stream()
			.collect(Collectors.groupingBy(aCase -> aCase.account + "\t" + aCase.step, Collectors.counting()));
		Map<String, Long> startsAsked = new HashMap<>();
		for (MadeUpAccount account : MadeUpAccount.all())
		{
			stepsWithTheirClues().keySet().forEach(step -> startsAsked.put(account.getName() + "\t" + step, (long) STARTS.size()));
		}
		assertEquals("every account and step has the judge's answer from every start", startsAsked, startsAnswered);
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

	private static boolean hasOnePlace(Step step)
	{
		return step.getKind() != Step.Kind.HOT_COLD && (step.getArea() != null || step.getTile() != null);
	}

	private static String pageOf(List<Case> cases)
	{
		Map<String, Step.Kind> kindByStep = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.collect(Collectors.toMap(Step::getKey, Step::getKind));
		List<Case> noRouteFirst = cases.stream()
			.sorted(Comparator.comparing((Case aCase) -> aCase.answer.getRoute() != null))
			.collect(Collectors.toList());
		long withoutARoute = cases.stream().filter(aCase -> aCase.answer.getRoute() == null).count();
		StringBuilder page = new StringBuilder("<!doctype html><meta charset=\"utf-8\"><title>Routes against the judge</title>"
			+ "<style>body{font:14px system-ui;margin:24px;background:#1e1e1e;color:#fff}table{border-collapse:collapse}"
			+ "td,th{border:1px solid #5a5a5a;padding:4px 8px;text-align:left;vertical-align:top}th{color:#dc8a00}"
			+ ".none{color:#ff6b6b}</style><h1>Routes against the judge</h1>");
		page.append("<p>").append(cases.size()).append(" cases. The judge has no route for ").append(withoutARoute)
			.append(": they come first. Times are each side's own, in ticks. v2 plans no route yet.</p>")
			.append("<table><tr><th>Account</th><th>Step</th><th>Start</th><th>Judge, ticks</th><th>Judge's route</th>"
				+ "<th>v2, ticks</th><th>v2's route</th></tr>");
		for (Case aCase : noRouteFirst)
		{
			TheJudge.Route route = aCase.answer.getRoute();
			page.append("<tr><td>").append(escaped(aCase.account)).append("</td><td>").append(escaped(kindByStep.get(aCase.step) + " " + aCase.step))
				.append("</td><td>").append(written(aCase.start)).append("</td>")
				.append(route == null
					? "<td class=\"none\">" + NO_ROUTE + "</td><td class=\"none\">" + escaped(aCase.answer.getWhyNoRoute()) + "</td>"
					: "<td>" + (route.getHalfTicks() + 1) / 2 + "</td><td>" + escaped(inWords(route)) + "</td>")
				.append("<td></td><td></td></tr>");
		}
		return page.append("</table>").toString();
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
