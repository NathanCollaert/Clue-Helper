package com.cluehelper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.cluehelper.guide.Guide;
import com.cluehelper.guide.MoveClicks;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Area;
import com.cluehelper.model.Step;
import com.cluehelper.model.Transport;
import com.cluehelper.player.ClueInHand;
import com.cluehelper.player.PlayerReader;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.route.RiskInWords;
import com.cluehelper.route.Route;
import com.cluehelper.route.RouteSearch;
import com.cluehelper.route.Routes;
import com.cluehelper.route.Supplies;
import com.cluehelper.travel.Course;
import com.cluehelper.travel.OpenRows;
import com.cluehelper.travel.Transports;
import com.cluehelper.travel.WalkCosts;
import com.cluehelper.travel.Walks;
import com.google.inject.Injector;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.inject.Inject;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.game.ItemManager;
import org.slf4j.LoggerFactory;

/** The development panel's lines about the route to the first step of the clue in hand. */
class RouteLines
{
	private static final long NANOS_PER_MILLI = 1_000_000;
	private static final int NEXT_BEST_SHOWN = 3;
	private static final long NANOS_PER_MICRO = 1_000;
	private static final List<Class<?>> LOGGING = List.of(Routes.class, Walks.class, MoveClicks.class);
	// The plugin listens to the tick at 0 (FactWatcher, beside RuneLite's own plugins), -1 (ClueInHand), -2
	// (PlayerReader) and -3 (Routes); the mock clue at -0.5.
	private static final float BEFORE_EVERY_LISTENER_AT_NOUGHT = 0.25f;
	private static final float AFTER_EVERY_LISTENER_AT_NOUGHT = -0.25f;
	private static final float JUST_BEFORE_PLAYER_READER = -1.5f;
	private static final float JUST_BEFORE_ROUTES = -2.5f;
	private static final float JUST_AFTER_ROUTES = -3.5f;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ScheduledExecutorService executor;

	@Inject
	private WalkCostOverlay walkCostOverlay;

	@Inject
	private ItemManager itemManager;

	@Inject
	private ConditionInWords conditionInWords;

	@Inject
	private EventBus eventBus;

	private final AppenderBase<ILoggingEvent> heard = new AppenderBase<>()
	{
		@Override
		protected void append(ILoggingEvent event)
		{
			hear(event.getFormattedMessage());
		}
	};
	private Consumer<String> gameLog;
	private final List<EventBus.Subscriber> bracket = new ArrayList<>();
	private final AtomicInteger asks = new AtomicInteger();
	private final AtomicInteger floods = new AtomicInteger();
	private final Timed tickTook = new Timed();
	private final Timed listenersAtNoughtTook = new Timed();
	private final Timed playerReaderTook = new Timed();
	private final Timed usableTook = new Timed();
	private final Timed toPutOnTook = new Timed();
	private final Timed openRowsTook = new Timed();
	private final Timed suppliesTook = new Timed();
	private final Timed openBanksTook = new Timed();
	private final Timed carryingAllTook = new Timed();
	private final Timed usableAfterTheBankTook = new Timed();
	private final Timed toPutOnAfterTheBankTook = new Timed();
	private final Timed openRowsAfterTheBankTook = new Timed();
	private final Timed toTakeTook = new Timed();
	private final Timed restOfTheTickTook = new Timed();
	private final Timed tickThatJudgedTook = new Timed();
	private final Timed tickThatJudgedNothingTook = new Timed();
	private final AtomicInteger judgings = new AtomicInteger();
	private final AtomicInteger ticksWithAClue = new AtomicInteger();
	private boolean judgedThisTick;
	private boolean judgedOnTheTickJustGone;
	private final Timed askToAnswer = new Timed();
	private final Timed askToFlood = new Timed();
	private final Timed handBack = new Timed();
	private volatile String lastWhy = "nothing yet";
	private volatile String lastSearch = "none yet";
	private int floodsSinceTheAsk;
	private volatile long askedAt;
	private volatile long countedSince = System.nanoTime();
	private long tickBegan;
	private long listenersAtNoughtBegan;
	private long playerReaderBegan;
	private Routes.Answer shown;

	/**
	 * Listens to what the plugin's route classes write to the debug log, and times the plugin's tick listener. Why a route
	 * was asked for and a move the game refused are lines of the game log.
	 */
	void listen(Consumer<String> gameLog)
	{
		this.gameLog = gameLog;
		heard.setContext((LoggerContext) LoggerFactory.getILoggerFactory());
		heard.start();
		for (Class<?> logging : LOGGING)
		{
			Logger logger = (Logger) LoggerFactory.getLogger(logging);
			logger.setLevel(Level.DEBUG);
			// Not to the console as well: a line a tick walked.
			logger.setAdditive(false);
			logger.addAppender(heard);
		}
		// Nothing else listens between the two round Routes or the two round PlayerReader, so each distance is that
		// listener's own. At nought FactWatcher listens beside RuneLite's own plugins: that distance is all of them.
		bracket.add(eventBus.register(GameTick.class, tick -> listenersAtNoughtBegan = System.nanoTime(), BEFORE_EVERY_LISTENER_AT_NOUGHT));
		bracket.add(eventBus.register(GameTick.class, tick -> listenersAtNoughtTook.add(microsSince(listenersAtNoughtBegan)), AFTER_EVERY_LISTENER_AT_NOUGHT));
		bracket.add(eventBus.register(GameTick.class, tick -> playerReaderBegan = System.nanoTime(), JUST_BEFORE_PLAYER_READER));
		bracket.add(eventBus.register(GameTick.class, tick ->
		{
			playerReaderTook.add(microsSince(playerReaderBegan));
			tickBegan = System.nanoTime();
		}, JUST_BEFORE_ROUTES));
		bracket.add(eventBus.register(GameTick.class, tick ->
		{
			long took = microsSince(tickBegan);
			tickTook.add(took);
			(judgedThisTick ? tickThatJudgedTook : tickThatJudgedNothingTook).add(took);
			judgedOnTheTickJustGone = judgedThisTick;
			judgedThisTick = false;
		}, JUST_AFTER_ROUTES));
	}

	private static long microsSince(long began)
	{
		return (System.nanoTime() - began) / NANOS_PER_MICRO;
	}

	private static long microsOf(Runnable work)
	{
		long began = System.nanoTime();
		work.run();
		return microsSince(began);
	}

	void stopListening()
	{
		LOGGING.forEach(logging -> ((Logger) LoggerFactory.getLogger(logging)).detachAppender(heard));
		bracket.forEach(eventBus::unregister);
		bracket.clear();
	}

	void resetCounts()
	{
		asks.set(0);
		floods.set(0);
		judgings.set(0);
		ticksWithAClue.set(0);
		countedSince = System.nanoTime();
		Stream.of(tickTook, listenersAtNoughtTook, playerReaderTook, usableTook, toPutOnTook, openRowsTook, suppliesTook,
			openBanksTook, carryingAllTook, usableAfterTheBankTook, toPutOnAfterTheBankTook, openRowsAfterTheBankTook, toTakeTook,
			restOfTheTickTook, tickThatJudgedTook, tickThatJudgedNothingTook, askToAnswer, askToFlood, handBack).forEach(Timed::reset);
	}

	private void hear(String line)
	{
		long now = System.nanoTime();
		if (line.startsWith("Route asked for: ") || line.startsWith("Refused by the game"))
		{
			gameLog.accept("ROUTE\t" + line);
		}
		if (line.startsWith("Route asked for: "))
		{
			lastWhy = line.substring("Route asked for: ".length());
			asks.incrementAndGet();
			if (askedAt == 0)
			{
				askedAt = now;
				floodsSinceTheAsk = 0;
			}
		}
		else if (line.startsWith("Flood made"))
		{
			floods.incrementAndGet();
			floodsSinceTheAsk++;
			askToFlood.add((now - askedAt) / NANOS_PER_MILLI);
		}
		else if (line.startsWith("Rows and teleports judged"))
		{
			judgings.incrementAndGet();
			judgedThisTick = true;
		}
		else if (line.startsWith("Route answered"))
		{
			askToAnswer.add((now - askedAt) / NANOS_PER_MILLI);
			lastSearch = (now - askedAt) / NANOS_PER_MILLI + " ms with " + floodsSinceTheAsk + " floods";
			askedAt = 0;
		}
	}

	/**
	 * Called every tick on the client thread: shows the route the plugin holds when it is another than last tick, why
	 * the plugin last searched, and what its searching costs. A route with other teleports is a line of the game log.
	 */
	void follow(Injector mainPlugin, BiConsumer<String, String> show, Consumer<String> gameLog)
	{
		show.accept("Route's searches", "last asked for: " + lastWhy + "; the last search took " + lastSearch + "; " + asks + " asks and " + floods + " floods in "
			+ (System.nanoTime() - countedSince) / NANOS_PER_MILLI / 60_000 + " min; ask to answer " + askToAnswer.in("ms")
			+ "; ask to the end of a flood " + askToFlood.in("ms"));
		show.accept("Route's tick", "the plugin's listener took " + tickTook.in("µs") + "; a hand back to the client thread " + handBack.in("µs"));
		show.accept("Ticks of the other listeners", "PlayerReader " + playerReaderTook.in("µs") + "; every listener at nought, FactWatcher and "
			+ "RuneLite's own plugins, " + listenersAtNoughtTook.in("µs"));
		timeTheJudgingInParts(mainPlugin, show);
		show.accept("Parts still to do", partsStillToDo(mainPlugin));
		show.accept("Wilderness risk", wildernessRisk(mainPlugin));
		Routes.Answer answer = mainPlugin.getInstance(Routes.class).getAnswer();
		if (answer == shown)
		{
			return;
		}
		Route route = answer.getRoute();
		List<Transport> teleportsBefore = shown == null || shown.getRoute() == null ? null : teleportsOf(shown.getRoute());
		List<Transport> teleports = route == null ? null : teleportsOf(route);
		shown = answer;
		String words = route == null ? "none: " + whyNone(answer)
			: inWords(route) + "; the deepest Wilderness level is " + mainPlugin.getInstance(Routes.class).wildernessLevelOf(route);
		show.accept("Route", words);
		show.accept("Owned nowhere for the step", answer.getLackedByTheStep() == null ? "nothing, or no step was judged"
			: conditionInWords.of(answer.getLackedByTheStep()));
		show.accept("Route uses up", route == null ? "nothing" : mainPlugin.getInstance(PlayerReader.class).state()
			.map(player -> usedUpInWords(route, new Supplies(player, null, Map.of(), mainPlugin.getInstance(Transports.class).usesTakenByVar(player))))
			.orElse("no player"));
		walkCostOverlay.showRoute(Optional.ofNullable(route));
		long handedOver = System.nanoTime();
		executor.execute(() -> clientThread.invokeLater(() -> handBack.add((System.nanoTime() - handedOver) / NANOS_PER_MICRO)));
		boolean wentOn = teleports != null && teleportsBefore != null && teleportsBefore.size() >= teleports.size()
			&& teleportsBefore.subList(teleportsBefore.size() - teleports.size(), teleportsBefore.size()).equals(teleports);
		if (wentOn)
		{
			return;
		}
		String change = "after " + lastWhy + ": " + words;
		show.accept("Route replaced", change);
		gameLog.accept("ROUTE\t" + change);
		if (teleports != null)
		{
			whatShowsTheNextBest(mainPlugin, show, gameLog, teleportsBefore).ifPresent(executor::execute);
		}
	}

	private String whyNone(Routes.Answer answer)
	{
		String rows = answer.getRows().stream().map(Transport::getName).distinct().collect(Collectors.joining(", "));
		switch (answer.getWhyNone())
		{
			case NOTHING_REACHES:
				return "the way is shut at " + rows + "; " + (answer.getLackedByTheWay() == null ? "nothing is lacking for it"
					: "lacking for it: " + conditionInWords.of(answer.getLackedByTheWay()));
			case STEP_CANNOT_BE_DONE:
				return "the step cannot be done yet; lacking for it: " + conditionInWords.of(answer.getLackedByTheStep());
			case CANNOT_BE_PAID:
				return "the player cannot pay, and these ran short: " + rows;
			case NO_WAY_IN_THE_DATA:
				return "the plugin's data has no way there, whatever the player has";
			case STEP_NOT_IN_THE_DATA:
				return "the plugin's data does not know this step";
			case NO_ONE_PLACE:
				return "the step has no one place";
			case NO_CLUE:
				return "no clue in hand";
			case OFF_THE_MAP:
				return "the player's place is not known: in an instance that is no house, or aboard a boat";
			case NO_PLAYER:
				return "no player is logged in";
			case BANK_NOT_SEEN:
				return "the bank was never opened";
			case HOUSE_NOT_SEEN:
				return "the house was never visited";
			case MAP_NOT_READ:
				return "the map is not read yet";
			case SEARCHING:
				return "searching";
			case IN_THE_WILDERNESS:
				return "the step is in the Wilderness, which is to be avoided";
			case ONLY_THROUGH_THE_WILDERNESS:
				return "every way goes through the Wilderness, which is to be avoided";
			case SEARCH_FAILED:
				return "the search threw an error, which is in the client's log";
		}
		throw new IllegalStateException("No words for " + answer.getWhyNone());
	}

	private static String wildernessRisk(Injector mainPlugin)
	{
		Optional<PlayerState> player = mainPlugin.getInstance(PlayerReader.class).state();
		Optional<Step> step = mainPlugin.getInstance(ClueInHand.class).steps().stream().findFirst();
		return player.isEmpty() || step.isEmpty() ? "no step in hand" : RiskInWords.of(mainPlugin.getInstance(Routes.class), step.get(), player.get());
	}

	/** How many parts of the step in hand come before its last and which of them are not done. */
	private static String partsStillToDo(Injector mainPlugin)
	{
		Optional<PlayerState> player = mainPlugin.getInstance(PlayerReader.class).state();
		Optional<Step> step = mainPlugin.getInstance(ClueInHand.class).steps().stream().findFirst();
		if (player.isEmpty() || step.isEmpty())
		{
			return "no step in hand";
		}
		Evaluator evaluator = mainPlugin.getInstance(Evaluator.class);
		List<Step.Part> before = step.get().getParts() == null ? List.of() : step.get().getParts();
		String stillToDo = before.stream()
			.filter(part -> !evaluator.holds(part.getDone(), player.get()))
			.map(part -> "a place of " + part.getPlace().getRectangles().size() + " spots, done with " + part.getDone())
			.collect(Collectors.joining("; "));
		return "of " + before.size() + " before the last: " + (stillToDo.isEmpty() ? "none" : stillToDo) + "; then the step itself";
	}

	/**
	 * On a tick the plugin judged, with a clue in hand, asks once more what its judging asked, each part timed apart:
	 * for the player as they stand, and for the player who took everything out at a bank. Asked only on those ticks,
	 * so the parts run as often as the plugin's own judging does. What is left of the plugin's listener when they are
	 * taken out is the rest: setting the question beside the last one, the refused rows, the step's area.
	 */
	private void timeTheJudgingInParts(Injector mainPlugin, BiConsumer<String, String> show)
	{
		Optional<PlayerState> player = mainPlugin.getInstance(PlayerReader.class).state();
		if (player.isEmpty() || mainPlugin.getInstance(ClueInHand.class).steps().isEmpty())
		{
			return;
		}
		ticksWithAClue.incrementAndGet();
		show.accept("Route's judging", "judged again on " + judgings + " of " + ticksWithAClue + " ticks with a clue; a tick that judged "
			+ tickThatJudgedTook.in("µs") + "; a tick that judged nothing " + tickThatJudgedNothingTook.in("µs"));
		if (!judgedOnTheTickJustGone)
		{
			return;
		}
		Transports transports = mainPlugin.getInstance(Transports.class);
		Evaluator evaluator = mainPlugin.getInstance(Evaluator.class);
		PlayerState state = player.get();
		ClueHelperConfig.SpellbookChanges allowed = mainPlugin.getInstance(ClueHelperConfig.class).allowedSpellbookChanges();
		AtomicReference<List<Transports.Usable>> usableNow = new AtomicReference<>();
		long usable = timed(usableTook, () -> usableNow.set(transports.usable(state, allowed)));
		long toPutOn = timed(toPutOnTook, () -> transports.toPutOn(state));
		long openRows = timed(openRowsTook, () -> transports.openRows(state, usableNow.get()));
		long supplies = timed(suppliesTook, () -> new Supplies(state, null, Map.of(), transports.usesTakenByVar(state)));
		long secondJudging = 0;
		if (evaluator.hasStorage(state, Remembered.Storage.BANK))
		{
			secondJudging = timed(openBanksTook, () -> transports.openBanks(state));
			AtomicReference<PlayerState> afterTheBank = new AtomicReference<>();
			Collection<Remembered.Seen> storages = evaluator.storagesToTakeFrom(state).values();
			secondJudging += timed(carryingAllTook, () -> afterTheBank.set(state.carryingAll(storages)));
			AtomicReference<List<Transports.Usable>> usableThen = new AtomicReference<>();
			AtomicReference<OpenRows> rowsThen = new AtomicReference<>();
			secondJudging += timed(usableAfterTheBankTook, () -> usableThen.set(transports.usable(afterTheBank.get(), allowed)));
			secondJudging += timed(toPutOnAfterTheBankTook, () -> transports.toPutOn(afterTheBank.get()));
			secondJudging += timed(openRowsAfterTheBankTook, () -> rowsThen.set(transports.openRows(afterTheBank.get(), usableThen.get())));
			Set<Transport> teleportsNow = usableNow.get().stream().map(Transports.Usable::getTransport).collect(Collectors.toSet());
			OpenRows rowsNow = transports.openRows(state, usableNow.get());
			PlayerState wearing = state.withCarriedWorn();
			PlayerState wearingAfterTheBank = afterTheBank.get().withCarriedWorn();
			secondJudging += timed(toTakeTook, () -> Stream.concat(
					usableThen.get().stream().map(Transports.Usable::getTransport).filter(teleport -> teleport.getStart() == null && !teleportsNow.contains(teleport)),
					rowsThen.get().openButNotIn(rowsNow).stream())
				.forEach(row -> evaluator.toTake(row.getNeeds(), wearing, wearingAfterTheBank, storages)));
		}
		restOfTheTickTook.add(Math.max(0, tickTook.last() - usable - toPutOn - openRows - supplies - secondJudging));
		show.accept("Route's tick in parts", "on the ticks that judged: usable " + usableTook.in("µs") + "; toPutOn " + toPutOnTook.in("µs")
			+ "; openRows " + openRowsTook.in("µs") + "; Supplies " + suppliesTook.in("µs") + "; the rest, worked out " + restOfTheTickTook.in("µs"));
		show.accept("Route's second judging in parts", "openBanks " + openBanksTook.in("µs") + "; carryingAll " + carryingAllTook.in("µs")
			+ "; usable " + usableAfterTheBankTook.in("µs") + "; toPutOn " + toPutOnAfterTheBankTook.in("µs") + "; openRows "
			+ openRowsAfterTheBankTook.in("µs") + "; toTake " + toTakeTook.in("µs"));
	}

	private static long timed(Timed timed, Runnable work)
	{
		long took = microsOf(work);
		timed.add(took);
		return took;
	}

	/** Refuses the first row of the held route whose name holds the typed text, as the guide will for a move the game refused. */
	void refuse(Injector mainPlugin, String typed, BiConsumer<String, String> show)
	{
		clientThread.invoke(() ->
		{
			Routes routes = mainPlugin.getInstance(Routes.class);
			Optional<Transport> row = Optional.ofNullable(routes.getAnswer().getRoute()).stream()
				.flatMap(route -> route.rows().stream())
				.filter(taken -> named(taken).toLowerCase().contains(typed.toLowerCase()))
				.findFirst();
			row.ifPresent(routes::refuse);
			show.accept("Refused", row.map(RouteLines::named).orElse("no row of the route is named " + typed));
		});
	}

	void refuseTheMoveForNow(Injector mainPlugin, BiConsumer<String, String> show)
	{
		clientThread.invoke(() ->
		{
			Optional<Transport> move = Optional.ofNullable(mainPlugin.getInstance(Guide.class).getShown()).map(Guide.Shown::getMove);
			move.ifPresent(mainPlugin.getInstance(Routes.class)::refuse);
			show.accept("Refused", move.map(RouteLines::named).orElse("no teleport or ride is ahead"));
		});
	}

	private static List<Transport> teleportsOf(Route route)
	{
		return route.getStretches().stream()
			.map(Course.Stretch::getMove)
			.filter(move -> move != null && move.getStart() == null)
			.collect(Collectors.toList());
	}

	/** A few times of one kind: the last, the slowest and the mean. */
	private static class Timed
	{
		private long last;
		private long slowest;
		private long sum;
		private long count;

		synchronized void add(long time)
		{
			last = time;
			slowest = Math.max(slowest, time);
			sum += time;
			count++;
		}

		synchronized long last()
		{
			return last;
		}

		synchronized void reset()
		{
			last = 0;
			slowest = 0;
			sum = 0;
			count = 0;
		}

		synchronized String in(String unit)
		{
			return count == 0 ? "not yet" : last + " " + unit + " last, " + sum / count + " mean, " + slowest + " slowest of " + count;
		}
	}

	/**
	 * On the client thread: asks what the plugin's own search asks on the way to the first place still to go to, so that
	 * the ways to begin it ranked can be shown.
	 * What comes back runs off the client thread, as it may flood.
	 */
	private Optional<Runnable> whatShowsTheNextBest(Injector mainPlugin, BiConsumer<String, String> show, Consumer<String> gameLog,
		List<Transport> teleportsBefore)
	{
		Optional<PlayerState> player = mainPlugin.getInstance(PlayerReader.class).state();
		Routes routes = mainPlugin.getInstance(Routes.class);
		List<Area> places = player.isEmpty() ? List.of() : mainPlugin.getInstance(ClueInHand.class).steps().stream().findFirst()
			.map(step -> routes.placesStillToDo(step, player.get()))
			.orElse(List.of());
		if (places.isEmpty())
		{
			return Optional.empty();
		}
		Transports transports = mainPlugin.getInstance(Transports.class);
		ClueHelperConfig config = mainPlugin.getInstance(ClueHelperConfig.class);
		List<Transports.Usable> usable = transports.usable(player.get(), config.allowedSpellbookChanges()).stream()
			.filter(row -> places.size() == 1 || !row.isSpellbookLeftChanged())
			.collect(Collectors.toList());
		List<Transports.Usable> teleports = usable.stream()
			.filter(row -> row.isOnPlayersSpellbook() && row.getTransport().getStart() == null)
			.collect(Collectors.toList());
		OpenRows rows = transports.openRows(player.get(), usable);
		Map<Transport, List<Integer>> toPutOn = transports.toPutOn(player.get());
		Walks walks = mainPlugin.getInstance(Walks.class);
		ClueHelperConfig.SaveConsumables saving = config.saveConsumables();
		Supplies supplies = new Supplies(player.get(), null, Map.of(), transports.usesTakenByVar(player.get()));
		ToIntFunction<Transport> feeOf = row -> supplies.feeOf(row, saving);
		return Optional.of(() ->
		{
			Optional<WalkCosts> costs = walks.costsTo(places.get(0), rows);
			// The ways far behind the best are shown too.
			costs.ifPresent(flood -> flood.settleTo(WalkCosts.EVERY_COST));
			long asked = System.nanoTime();
			RouteSearch.Start start = routes.startOf(player.get().getTile(), teleports, toPutOn, rows);
			show.accept("Route's ways out", start.getWaysOut().size() + " walks to where a teleport works, found in "
				+ (System.nanoTime() - asked) / NANOS_PER_MILLI + " ms");
			List<RouteSearch.FirstMove> ranked = costs.map(reached -> RouteSearch.firstMoves(start, reached, feeOf)).orElse(List.of());
			show.accept("Route's rank", "Save consumables is " + saving + "; Use the bank is " + (config.useTheBank() ? "on" : "off")
				+ "; Spellbook changes is " + config.allowedSpellbookChanges() + "; Avoid Wilderness is " + config.avoidWilderness() + (ranked.isEmpty() ? "" : "; best before anything is counted: "
				+ inWords(ranked.get(0))));
			if (teleportsBefore != null && !ranked.isEmpty())
			{
				String why = ranked.stream()
					.filter(first -> first.teleports().equals(teleportsBefore))
					.findFirst()
					.map(before -> "the one before, " + inWords(before) + ", ranks " + (before.rank() - ranked.get(0).rank()) / 2.0
						+ " ticks behind the best from here")
					.orElse("the one before cannot be taken any more");
				show.accept("Route replaced because", why);
				gameLog.accept("ROUTE\tbecause " + why);
			}
			show.accept("Route's next best", costs.isEmpty() ? "no map yet" : ranked.stream()
				.skip(1)
				.limit(NEXT_BEST_SHOWN)
				.map(RouteLines::inWords)
				.collect(Collectors.joining("; ")));
		});
	}

	private static String inWords(RouteSearch.FirstMove first)
	{
		String walkOut = first.getWalkOut() == null ? "" : "after a walk of " + first.getWalkOut().halfTicks() / 2.0 + " ";
		String before = first.getTeleportBefore() == null ? "" : named(first.getTeleportBefore().getTransport()) + ", then ";
		return walkOut + before + (first.getTeleport() == null ? "On foot" : named(first.getTeleport().getTransport()))
			+ ", " + first.getHalfTicks() / 2.0 + (first.getFee() == 0 ? "" : " (rank " + first.rank() / 2.0 + ")");
	}

	/** Each row of the route that spends something, with how often the player can still use it. */
	private static String usedUpInWords(Route route, Supplies supplies)
	{
		String rows = route.rows().stream()
			.filter(row -> row.getUsesUp() != null || row.getCharge() != null)
			.map(row -> named(row) + " (fee " + row.getFee() / 2.0 + ", "
				+ (supplies.usesLeft(row) >= Supplies.PLENTY ? "plenty of uses" : supplies.usesLeft(row) + " uses") + " left)")
			.collect(Collectors.joining("; "));
		return rows.isEmpty() ? "nothing" : rows;
	}

	private String inWords(Route route)
	{
		List<String> lines = route.getStretches().stream().map(stretch -> inWords(stretch, route)).collect(Collectors.toList());
		for (int part = route.getPartsAfterStretches().size() - 1; part >= 0; part--)
		{
			lines.add(route.getPartsAfterStretches().get(part), "Part " + (part + 1) + "'s place, part " + (part + 2) + " begins");
		}
		Route.BankStop stop = route.getStop();
		if (stop != null)
		{
			String withdraw = stop.getWithdrawals().stream()
				.map(withdrawal -> itemManager.getItemComposition(withdrawal.getItem()).getName() + " x" + withdrawal.getAmount()
					+ (withdrawal.getFrom() == Remembered.Storage.GROUP_STORAGE ? " (group storage)" : ""))
				.collect(Collectors.joining(", "));
			String deposit = stop.getDeposits().entrySet().stream()
				.map(kind -> itemManager.getItemComposition(kind.getKey()).getName() + " x" + kind.getValue())
				.collect(Collectors.joining(", "));
			String where = stop.getBank().isOpen() ? "At the open bank" : "Bank: " + stop.getBank().getName();
			lines.add(stop.getAfterStretches(), where + ", " + stop.halfTicks() / 2.0 + " ticks" + (deposit.isEmpty() ? "" : "; Deposit: " + deposit)
				+ (withdraw.isEmpty() ? "" : "; Withdraw: " + withdraw));
		}
		return (lines.isEmpty() ? "here already" : String.join("; ", lines)) + "; " + route.ticks() + " ticks in all";
	}

	private String inWords(Course.Stretch stretch, Route route)
	{
		String crossings = stretch.getCrossings().stream()
			.map(crossing -> putOnBefore(crossing.getRow(), route) + crossing.getRow().getName())
			.collect(Collectors.joining(", "));
		return (stretch.getMove() == null ? "Walk " + compassOf(stretch) : putOnBefore(stretch.getMove(), route) + named(stretch.getMove()))
			+ ", " + stretch.getHalfTicks() / 2.0 + " ticks" + (crossings.isEmpty() ? "" : " (" + crossings + ")");
	}

	private String putOnBefore(Transport row, Route route)
	{
		List<Integer> items = route.getToPutOn().get(row);
		return items == null ? "" : "Put on: " + items.stream()
			.map(item -> itemManager.getItemComposition(item).getName())
			.collect(Collectors.joining(", ")) + ", then ";
	}

	/** Where a walk ends as seen from where it begins: "south", "north-east", or nothing for a walk that comes back. */
	private static String compassOf(Course.Stretch walk)
	{
		WorldPoint from = walk.getTiles().get(0);
		WorldPoint to = walk.getTiles().get(walk.getTiles().size() - 1);
		int east = to.getX() - from.getX();
		int north = to.getY() - from.getY();
		String northOrSouth = Math.abs(north) * 2 < Math.abs(east) ? "" : north > 0 ? "north" : "south";
		String eastOrWest = Math.abs(east) * 2 < Math.abs(north) ? "" : east > 0 ? "east" : "west";
		return east == 0 && north == 0 ? "" : northOrSouth + (northOrSouth.isEmpty() || eastOrWest.isEmpty() ? "" : "-") + eastOrWest;
	}

	private static String named(Transport move)
	{
		return move.getDestination() == null ? move.getName() : move.getName() + ": " + move.getDestination();
	}
}
