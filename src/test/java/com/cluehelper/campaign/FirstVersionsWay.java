package com.cluehelper.campaign;

import com.cluehelper.*;
import com.cluehelper.campaign.Ways.*;
import com.cluehelper.data.BakedFile;
import com.cluehelper.guide.Recorder;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import com.cluehelper.route.*;
import com.google.gson.*;
import com.google.inject.Injector;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntFunction;
import java.util.stream.*;
import javax.inject.*;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;
import net.runelite.http.api.RuneLiteAPI;

/** Asks the plugin's first version once a step how it would go there from where the player stands. For the client thread. */
@Slf4j
@Singleton
class FirstVersionsWay
{
	private static final String WALK = "WALK";
	private static final String BANK = "BANK";
	private static final String BANK_STOP = "Bank stop";
	private static final String ITS_OWN_TICKS = "Its ticks are its own, typed in from play: compare the ways, not the ticks.";
	private static final Gson GSON = RuneLiteAPI.GSON.newBuilder().setPrettyPrinting()
		.registerTypeAdapter(WorldPoint.class, (JsonSerializer<WorldPoint>) (tile, type, context) -> new JsonPrimitive(MoveTimer.inWords(tile)))
		.registerTypeAdapter(WorldPoint.class, (JsonDeserializer<WorldPoint>) (tile, type, context) -> tileOf(tile.getAsString())).create();

	@Inject
	private Client client;

	@Inject
	private MockClue mockClue;

	@Inject
	private BakedFile bakedFile;

	private Routes routes;
	private Recorder recorder;
	private ClueHelperConfig config;

	/** Not the executor every plugin shares: the slowest search takes two seconds, and the plugin's own would wait for it. */
	private final ExecutorService searches = Executors.newSingleThreadExecutor(FirstVersionsWay::behindEverythingElse);
	/** Null until the first step begins. */
	private CompletableFuture<FirstVersion> firstVersion;
	/** Null until the step has a route to lay it beside. */
	private Asked asked;

	@Value
	private static class FirstVersion
	{
		TheJudge judge;
		Map<String, List<SignedOff.Line>> linesByKey;
	}

	@Value
	private static class Asked
	{
		String recording;
		/** The line of the recording at which it was asked. */
		int line;
		WorldPoint standingOn;
		Way thePlugins;
		/** Null where it could not be asked. */
		String key;
		List<SignedOff.Line> signedOff;
		CompletableFuture<TheJudge.LiveAnswer> answer;

		private boolean isAnswered()
		{
			return answer.isDone() && !answer.isCompletedExceptionally();
		}
	}

	/** The form of the file. */
	@Value
	private static class Written
	{
		String key;
		int line;
		WorldPoint askedFrom;
		TheJudge.Route route;
		String whyNone;
		List<SignedOff.Line> signedOff;
	}

	void start(Injector mainPlugin)
	{
		routes = mainPlugin.getInstance(Routes.class);
		recorder = mainPlugin.getInstance(Recorder.class);
		config = mainPlugin.getInstance(ClueHelperConfig.class);
	}

	private static Thread behindEverythingElse(Runnable work)
	{
		Thread thread = new Thread(work, "first-versions-way");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	}

	void forgetTheLastStep()
	{
		asked = null;
		if (firstVersion == null)
		{
			firstVersion = CompletableFuture.supplyAsync(this::load, searches);
		}
	}

	private FirstVersion load()
	{
		TheJudge judge = TheJudge.onThisPc().orElseThrow(() -> new IllegalStateException("There is no first version at " + TheJudge.JAR.toAbsolutePath()));
		judge.getReadyForRoutes();
		return new FirstVersion(judge, bakedFile.load("signed-off-lines", SignedOff.class).stream().collect(Collectors.toMap(SignedOff::getKey, SignedOff::getLines)));
	}

	/** For every tick of a step. */
	void see(PlayerState player)
	{
		Routes.Answer answer = routes.getAnswer();
		if (asked == null && firstVersion.isDone() && !CampaignFlags.LOADING.contains(answer.getWhyNone()))
		{
			recorder.openFile().ifPresent(recording -> asked = ask(player, answer, recording));
		}
	}

	private Asked ask(PlayerState player, Routes.Answer answer, String recording)
	{
		int line = recorder.ticksInTheOpenFile();
		Way thePlugins = wayOf(answer);
		try
		{
			FirstVersion known = firstVersion.join();
			boolean isToDepositFirst = stopOf(answer).filter(stop -> !stop.getDeposits().isEmpty()).isPresent();
			TheJudge.Question question = known.getJudge().questionOf(player, mockClue.clueScrollPlugin(), client, config, isToDepositFirst);
			CompletableFuture<TheJudge.LiveAnswer> found = CompletableFuture.supplyAsync(question::answer, searches);
			found.exceptionally(this::sayWhy);
			return new Asked(recording, line, player.getTile(), thePlugins, question.getKey(), known.getLinesByKey().get(question.getKey()), found);
		}
		catch (RuntimeException e)
		{
			sayWhy(e);
			return new Asked(recording, line, player.getTile(), thePlugins, null, null, CompletableFuture.failedFuture(e));
		}
	}

	/** No warning: that would flag the step, which is not at fault. */
	private TheJudge.LiveAnswer sayWhy(Throwable failed)
	{
		log.info("The first version could not be asked", failed);
		return null;
	}

	private static WorldPoint tileOf(String written)
	{
		int[] numbers = Stream.of(written.split(" ")).mapToInt(Integer::parseInt).toArray();
		return new WorldPoint(numbers[0], numbers[1], numbers[2]);
	}

	/** @param written the file beside a recording */
	static Way read(String written, IntFunction<String> nameOfItem)
	{
		Written read = GSON.fromJson(written, Written.class);
		return wayOf(read.getRoute(), read.getWhyNone(), nameOfItem);
	}

	/** Beside the recording. A step that ended before the answer came has none. */
	void endTheStep()
	{
		if (asked != null && asked.isAnswered())
		{
			TheJudge.LiveAnswer found = asked.getAnswer().join();
			recorder.writeTheFirstVersionsWay(asked.getRecording(), GSON.toJson(new Written(asked.getKey(), asked.getLine(), found.getAskedFrom(),
				found.getAnswer().getRoute(), whyNone(found.getAnswer()), asked.getSignedOff())));
		}
	}

	/** Empty until it is asked. */
	Optional<Ways> besideThePlugins()
	{
		return Optional.ofNullable(asked).map(step -> Ways.builder()
			.thePlugins(step.getThePlugins())
			.theFirstVersions(step.isAnswered() ? wayOf(step.getAnswer().join().getAnswer().getRoute(), whyNone(step.getAnswer().join().getAnswer()), this::nameOfItem)
				: Way.none(step.getAnswer().isDone() ? "Could not be asked: the log says why." : "Being asked..."))
			.about(step.isAnswered() ? about(step.getStandingOn(), step.getAnswer().join()) : null)
			.signedOff(step.getSignedOff())
			.build());
	}

	private static String about(WorldPoint standingOn, TheJudge.LiveAnswer found)
	{
		int tilesAway = found.getAskedFrom().distanceTo2D(standingOn);
		String elsewhere = tilesAway <= 1 ? "" : "Asked from " + MoveTimer.inWords(found.getAskedFrom()) + ", " + tilesAway + " tiles from you: it can start only there. ";
		return elsewhere + (found.getAnswer().getRoute() == null ? "" : ITS_OWN_TICKS);
	}

	private Way wayOf(Routes.Answer answer)
	{
		Route route = answer.getRoute();
		if (route == null)
		{
			return Way.none("No route: " + CampaignPanel.inWords(answer.getWhyNone()).toLowerCase() + ".");
		}
		List<Leg> legs = route.getStretches().stream()
			.map(stretch -> new Leg(stretch.getMove() == null ? "Walk" : nameOf(stretch.getMove()), stretch.getHalfTicks()))
			.collect(Collectors.toList());
		stopOf(answer).ifPresent(stop -> legs.add(stop.getAfterStretches(), new Leg(BANK_STOP, stop.halfTicks())));
		return new Way(withTheRest(legs, route.halfTicks(), "Put things on"), route.halfTicks(), stopOf(answer).map(this::whatIsMoved).orElse(null));
	}

	private static Optional<Route.BankStop> stopOf(Routes.Answer answer)
	{
		return Optional.ofNullable(answer.getRoute()).map(Route::getStop);
	}

	private static String nameOf(Transport move)
	{
		return move.getName() + (move.getDestination() == null ? "" : ": " + move.getDestination());
	}

	private String whatIsMoved(Route.BankStop stop)
	{
		return Stream.of(inWords("Deposits ", stop.getDeposits().keySet().stream(), this::nameOfItem),
				inWords("Takes ", stop.getWithdrawals().stream().map(Route.Withdrawal::getItem), this::nameOfItem))
			.flatMap(Optional::stream).collect(Collectors.joining(". "));
	}

	private String nameOfItem(int item)
	{
		return client.getItemDefinition(item).getName();
	}

	private static Optional<String> inWords(String moved, Stream<Integer> items, IntFunction<String> nameOfItem)
	{
		String names = items.distinct().map(nameOfItem::apply).collect(Collectors.joining(", "));
		return names.isEmpty() ? Optional.empty() : Optional.of(moved + names);
	}

	private static Way wayOf(TheJudge.Route route, String whyNone, IntFunction<String> nameOfItem)
	{
		if (route == null)
		{
			return Way.none("No route. " + whyNone);
		}
		int notInALeg = route.getHalfTicks() - route.getLegs().stream().mapToInt(TheJudge.Leg::getHalfTicks).sum();
		List<Leg> legs = route.getLegs().stream()
			.map(leg -> new Leg(nameOf(leg), leg.getHalfTicks() + (leg.getKind().equals(BANK) ? notInALeg : 0)))
			.collect(Collectors.toList());
		return new Way(withTheRest(legs, route.getHalfTicks(), "Not said what for"), route.getHalfTicks(),
			inWords("Takes ", route.getWithdrawn().stream().map(TheJudge.Withdrawal::getItem), nameOfItem).orElse(null));
	}

	private static String nameOf(TheJudge.Leg leg)
	{
		return leg.getKind().equals(BANK) ? BANK_STOP : leg.getName() == null || leg.getKind().equals(WALK) ? CampaignPanel.inWords(leg.getKind()) : leg.getName();
	}

	/** Its lines follow each other as in a list. Null with a route. */
	private static String whyNone(TheJudge.Answer answer)
	{
		return answer.getWhyNoRoute() == null ? null : answer.getWhyNoRoute().replace(":; - ", ": ").replace("; - ", ", ");
	}

	/** The legs that take any time, and one more for what the total has beyond them. */
	private static List<Leg> withTheRest(List<Leg> legs, int halfTicks, String rest)
	{
		int notInALeg = halfTicks - legs.stream().mapToInt(Leg::getHalfTicks).sum();
		return Stream.concat(legs.stream(), Stream.of(new Leg(rest, notInALeg))).filter(leg -> leg.getHalfTicks() > 0).collect(Collectors.toList());
	}
}
