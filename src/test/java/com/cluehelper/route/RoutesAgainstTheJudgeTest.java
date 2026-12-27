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
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

/**
 * Sets v2's routes beside the judge's, for the made-up accounts, the steps with a place and four starts: a spread of the
 * steps with the other tests, and every step when asked for, with gradlew wholeTestSet. The judge's answers are two files
 * of the recordings repository; its search runs only to write those, with -DwriteTheJudgesRoutes=true.
 */
public class RoutesAgainstTheJudgeTest
{
	private static final Path CASES = TheJudge.JAR.resolveSibling(Path.of("..", "routes", "judge-routes.tsv")).normalize();
	private static final Path CASES_WITH_THE_BANK = CASES.resolveSibling("judge-routes-with-the-bank.tsv");
	private static final Path PAGES = Path.of("build", "pages");
	private static final Path FOUND = Path.of("build");
	/** The judge starts from level 37 for it, deeper than any teleport works, on open ground with no web or lava round it. */
	private static final WorldPoint DEEP_IN_THE_WILDERNESS = new WorldPoint(3320, 3800, 0);
	private static final List<WorldPoint> STARTS = List.of(
		new WorldPoint(3222, 3218, 0), new WorldPoint(2662, 3305, 0), new WorldPoint(1697, 3140, 0), DEEP_IN_THE_WILDERNESS);
	private static final int STEPS_OF_THE_SPREAD = 40;
	// Each thread keeps floods and tables of its own: about 75 MB.
	private static final int THREADS = 4;
	private static final int STEPS_BETWEEN_TWO_LINES_OF_PROGRESS = 50;
	private static final String BETWEEN_STEPS = ";";
	private static final String HEADING = "account\tstep\tstart\thalf ticks\twhy no route\tlegs";

	@Test
	public void writeTheJudgesRoutes() throws Exception
	{
		assumeTrue(Boolean.getBoolean("writeTheJudgesRoutes"));
		String writtenBy = "# Written by the plugin's test RoutesAgainstTheJudgeTest with -DwriteTheJudgesRoutes=true, from " + TheJudge.JAR.getFileName() + ".";
		String aStart = "# A start is the tile nearest to the asked one that the judge can start a walk from. Times are the judge's own.";
		List<String> withWhatIsCarried = new ArrayList<>(List.of(
			"# The judge's route for each made-up account, step with a place and start, with what the account carries and wears",
			"# only: no bank stop, nothing weighed for what a move uses up. An account on another spellbook than the standard one",
			"# may change spellbook, the others may not.",
			writtenBy, aStart, HEADING));
		List<String> withTheBank = new ArrayList<>(List.of(
			"# The judge's route for each made-up account, step with a place and start, where it may also stop at a bank once and",
			"# take what the account has banked or in its group storage: the quicker of that and the route with what is carried",
			"# and worn. Nothing weighed for what a move uses up. An account on another spellbook than the standard one may",
			"# change spellbook, the others may not. A stop is a leg of the kind BANK, at the tile it is made on; the last",
			"# cell is what is taken there, each as where from, the item and how many.",
			writtenBy, aStart, HEADING + "\twithdrawn"));
		Map<String, ClueScroll> clueByStep = stepsWithTheirClues();
		List<JudgeComparison.Case[]> answered = inParallel(clueByStep.keySet(), () ->
		{
			TheJudge judge = TheJudge.onThisPc().orElseThrow();
			List<WorldPoint> starts = STARTS.stream().map(judge::nearestStart).collect(Collectors.toList());
			return step -> MadeUpAccount.all().stream()
				.flatMap(account -> starts.stream().map(start -> new JudgeComparison.Case[]{
					new JudgeComparison.Case(account.getName(), step, start, judge.route(account, clueByStep.get(step), start)),
					new JudgeComparison.Case(account.getName(), step, start, judge.routeWithTheBank(account, clueByStep.get(step), start))}))
				.collect(Collectors.toList());
		});
		answered.stream().map(both -> both[0].written()).sorted().forEach(withWhatIsCarried::add);
		answered.stream().map(both -> both[1].writtenWithWhatIsWithdrawn()).sorted().forEach(withTheBank::add);
		Files.createDirectories(CASES.getParent());
		Files.write(CASES, withWhatIsCarried);
		Files.write(CASES_WITH_THE_BANK, withTheBank);
	}

	@Test
	public void theJudgeHasAnAnswerForEveryCase() throws IOException
	{
		assumeTheJudgesRoutesAreHere();
		Set<String> asked = MadeUpAccount.all().stream()
			.flatMap(account -> stepsWithTheirClues().keySet().stream().map(step -> account.getName() + "\t" + step))
			.collect(Collectors.toSet());
		for (Path file : List.of(CASES, CASES_WITH_THE_BANK))
		{
			try (Stream<String> lines = Files.lines(file))
			{
				Map<String, Long> startsAnswered = lines
					.filter(RoutesAgainstTheJudgeTest::isACase)
					.collect(Collectors.groupingBy(line -> line.substring(0, line.indexOf('\t', line.indexOf('\t') + 1)), Collectors.counting()));
				assertEquals("every account and step has the judge's answer in " + file, asked, startsAnswered.keySet());
				assertEquals("from every start", Set.of((long) STARTS.size()), Set.copyOf(startsAnswered.values()));
			}
		}
	}

	@Test
	public void differsFromTheJudgeOnlyWhereThatHasBeenRead() throws Exception
	{
		assumeTheJudgesRoutesAreHere();
		failOnWhatIsNotRead(compared(aSpreadOf(stepsWithTheirClues().keySet()), "Routes against the judge", "routes-against-the-judge", false));
	}

	/** Every step with a place, or only those named with -Dsteps=, parted by semicolons. */
	@Test
	public void theWholeTestSet() throws Exception
	{
		assumeTrue("Skipped: asked for with gradlew wholeTestSet", Boolean.getBoolean("wholeTestSet"));
		assumeTheJudgesRoutesAreHere();
		Set<String> every = stepsWithTheirClues().keySet();
		Set<String> named = Stream.of(System.getProperty("steps", "").split(BETWEEN_STEPS)).filter(step -> !step.isEmpty()).collect(Collectors.toSet());
		assertEquals("Steps named that are none with a place", Set.of(), named.stream().filter(step -> !every.contains(step)).collect(Collectors.toSet()));
		failOnWhatIsNotRead(compared(named.isEmpty() ? every : named, "The whole test set", "the-whole-test-set", named.isEmpty()));
	}

	private static void assumeTheJudgesRoutesAreHere()
	{
		assumeTrue("Skipped: the judge's routes are not at " + CASES.toAbsolutePath(), Files.exists(CASES) && Files.exists(CASES_WITH_THE_BANK));
	}

	/** Compares the steps, and writes the page and a file with a line for each case. */
	private static List<JudgeComparison.Compared> compared(Set<String> steps, String title, String file, boolean isEveryStep) throws Exception
	{
		long before = System.nanoTime();
		Map<String, List<JudgeComparison.Case>> casesByStep = casesOf(steps, CASES).stream().collect(Collectors.groupingBy(JudgeComparison.Case::getStep));
		Map<String, JudgeComparison.Case> withTheBankByCase = casesOf(steps, CASES_WITH_THE_BANK).stream()
			.collect(Collectors.toMap(JudgeComparison.Case::key, aCase -> aCase));
		List<JudgeComparison.Compared> compared = inParallel(steps, () ->
		{
			JudgeComparison comparison = new JudgeComparison();
			return step -> casesByStep.getOrDefault(step, List.of()).stream()
				.flatMap(aCase -> comparison.compared(aCase, withTheBankByCase.get(aCase.key())).stream())
				.collect(Collectors.toList());
		});
		String howItWasAsked = String.format("%,d accounts, %,d steps and %,d starts: %,d cases, asked in %.1f minutes with %d threads.", MadeUpAccount.all().size(), steps.size(),
			STARTS.size(), compared.size() / 2, (System.nanoTime() - before) / 1e9 / 60, THREADS);
		System.out.println(howItWasAsked);
		System.out.println("Not compared, as the judge's routes hold none for them: " + steps.stream().filter(step -> !casesByStep.containsKey(step)).collect(Collectors.toList()));
		List<ReadDifference> read = ReadDifference.all();
		List<ReadDifference> rowsNoCaseNeeds = !isEveryStep ? List.of() : read.stream()
			.filter(row -> compared.stream().noneMatch(row::covers))
			.collect(Collectors.toList());
		Files.createDirectories(PAGES);
		Files.write(PAGES.resolve(file + ".html"), List.of(new JudgeComparisonPage(title, compared, read).written(howItWasAsked, rowsNoCaseNeeds)));
		Files.write(FOUND.resolve(file + ".tsv"), compared.stream().map(JudgeComparison.Compared::written).sorted().collect(Collectors.toList()));
		return compared;
	}

	private static void failOnWhatIsNotRead(List<JudgeComparison.Compared> compared) throws IOException
	{
		assertEquals("Cases where v2's route with a stop at a bank is slower than its route without", List.of(), compared.stream()
			.filter(JudgeComparison.Compared::isSlowerThanWithoutAStop)
			.collect(Collectors.toList()));
		List<ReadDifference> read = ReadDifference.all();
		assertEquals("Differences with the judge's routes that are not in " + ReadDifference.TABLE + "; the page in " + PAGES.toAbsolutePath() + " has them first", "", compared.stream()
			.filter(one -> one.isADifference() && read.stream().noneMatch(row -> row.covers(one)))
			.map(JudgeComparison.Compared::written)
			.sorted()
			.collect(Collectors.joining("\n")));
	}

	private static List<JudgeComparison.Case> casesOf(Set<String> steps, Path file) throws IOException
	{
		try (Stream<String> lines = Files.lines(file))
		{
			return lines
				.filter(line -> isACase(line) && steps.contains(line.split("\t", 3)[1]))
				.map(JudgeComparison.Case::read)
				.collect(Collectors.toList());
		}
	}

	private static boolean isACase(String line)
	{
		return !line.startsWith("#") && !line.startsWith(HEADING);
	}

	/** What a thread works with, and what it does with each step. */
	private interface Worker<T>
	{
		List<T> work(String step);
	}

	/** One that leaves the computer to whoever works on it meanwhile. */
	private static Thread lowThread(Runnable work)
	{
		Thread thread = new Thread(work);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	}

	private static <T> List<T> inParallel(Set<String> steps, Callable<Worker<T>> aWorker) throws Exception
	{
		Queue<String> toDo = new ConcurrentLinkedQueue<>(steps);
		AtomicInteger done = new AtomicInteger();
		ExecutorService executor = Executors.newFixedThreadPool(THREADS, RoutesAgainstTheJudgeTest::lowThread);
		try
		{
			List<Future<List<T>>> parts = executor.invokeAll(Collections.nCopies(THREADS, () ->
			{
				Worker<T> worker = aWorker.call();
				List<T> all = new ArrayList<>();
				for (String step = toDo.poll(); step != null; step = toDo.poll())
				{
					all.addAll(worker.work(step));
					if (done.incrementAndGet() % STEPS_BETWEEN_TWO_LINES_OF_PROGRESS == 0)
					{
						System.out.println(done.get() + " of " + steps.size() + " steps");
					}
				}
				return all;
			}));
			List<T> all = new ArrayList<>();
			for (Future<List<T>> part : parts)
			{
				all.addAll(part.get());
			}
			return all;
		}
		finally
		{
			executor.shutdownNow();
		}
	}

	/** Every baked step with a place, each with its clue of the Clue Scroll plugin. A kill's step has an area and no tile, but for one. */
	private static Map<String, ClueScroll> stepsWithTheirClues()
	{
		Map<String, Step> stepByKey = stepByKey();
		Map<String, ClueScroll> clueByKey = new TreeMap<>();
		for (ClueScroll clue : MockClue.everyEntry())
		{
			ClueKeys.keyOf(clue, stepByKey::containsKey)
				.filter(key -> hasAPlace(stepByKey.get(key)))
				.ifPresent(key -> clueByKey.putIfAbsent(key, clue));
		}
		return clueByKey;
	}

	private static boolean hasAPlace(Step step)
	{
		return step.getKind() != Step.Kind.HOT_COLD && (step.getTile() != null || step.getArea() != null);
	}

	/** Forty steps with a tile, and every step that asks a monster's key or a kill. */
	private static Set<String> aSpreadOf(Set<String> steps)
	{
		Map<String, Step> stepByKey = stepByKey();
		List<String> withATile = steps.stream().filter(key -> stepByKey.get(key).getTile() != null).collect(Collectors.toList());
		Predicate<Step> asksAKeyOrAKill = step -> step.getTile() == null || step.getParts() != null && step.getKind() != Step.Kind.SKILL_CHALLENGE;
		return Stream.concat(
			IntStream.range(0, STEPS_OF_THE_SPREAD).mapToObj(step -> withATile.get(step * withATile.size() / STEPS_OF_THE_SPREAD)),
			steps.stream().filter(key -> asksAKeyOrAKill.test(stepByKey.get(key)))).collect(Collectors.toCollection(LinkedHashSet::new));
	}

	private static Map<String, Step> stepByKey()
	{
		return new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream().collect(Collectors.toMap(Step::getKey, step -> step));
	}
}
