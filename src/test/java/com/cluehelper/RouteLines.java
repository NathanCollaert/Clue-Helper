package com.cluehelper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.cluehelper.model.Area;
import com.cluehelper.model.Step;
import com.cluehelper.model.Transport;
import com.cluehelper.player.ClueInHand;
import com.cluehelper.player.PlayerReader;
import com.cluehelper.player.PlayerState;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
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
	private static final List<Class<?>> LOGGING = List.of(Routes.class, Walks.class);
	// The plugin's Routes listens to the tick at -3.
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
	private EventBus eventBus;

	private final AppenderBase<ILoggingEvent> heard = new AppenderBase<>()
	{
		@Override
		protected void append(ILoggingEvent event)
		{
			hear(event.getFormattedMessage());
		}
	};
	private final List<EventBus.Subscriber> bracket = new ArrayList<>();
	private final AtomicInteger asks = new AtomicInteger();
	private final AtomicInteger floods = new AtomicInteger();
	private final Timed tickTook = new Timed();
	private final Timed askToAnswer = new Timed();
	private final Timed askToFlood = new Timed();
	private final Timed handBack = new Timed();
	private volatile String lastWhy = "nothing yet";
	private volatile long askedAt;
	private volatile long countedSince = System.nanoTime();
	private long tickBegan;
	private Routes.Answer shown;

	/** Listens to what the plugin's route classes write to the debug log, and times the plugin's tick listener. */
	void listen()
	{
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
		// Nothing else listens between these two, so the time between them is the plugin's own listener.
		bracket.add(eventBus.register(GameTick.class, tick -> tickBegan = System.nanoTime(), JUST_BEFORE_ROUTES));
		bracket.add(eventBus.register(GameTick.class, tick -> tickTook.add((System.nanoTime() - tickBegan) / NANOS_PER_MICRO), JUST_AFTER_ROUTES));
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
		countedSince = System.nanoTime();
		Stream.of(tickTook, askToAnswer, askToFlood, handBack).forEach(Timed::reset);
	}

	private void hear(String line)
	{
		long now = System.nanoTime();
		if (line.startsWith("Route asked for: "))
		{
			lastWhy = line.substring("Route asked for: ".length());
			asks.incrementAndGet();
			if (askedAt == 0)
			{
				askedAt = now;
			}
		}
		else if (line.startsWith("Flood made"))
		{
			floods.incrementAndGet();
			askToFlood.add((now - askedAt) / NANOS_PER_MILLI);
		}
		else if (line.startsWith("Route answered"))
		{
			askToAnswer.add((now - askedAt) / NANOS_PER_MILLI);
			askedAt = 0;
		}
	}

	/**
	 * Called every tick on the client thread: shows the route the plugin holds when it is another than last tick, why
	 * the plugin last searched, and what its searching costs. A route with other teleports is a line of the game log.
	 */
	void follow(Injector mainPlugin, BiConsumer<String, String> show, Consumer<String> gameLog)
	{
		show.accept("Route's searches", "last asked for: " + lastWhy + "; " + asks + " asks and " + floods + " floods in "
			+ (System.nanoTime() - countedSince) / NANOS_PER_MILLI / 60_000 + " min; ask to answer " + askToAnswer.in("ms")
			+ "; ask to the end of a flood " + askToFlood.in("ms"));
		show.accept("Route's tick", "the plugin's listener took " + tickTook.in("µs") + "; a hand back to the client thread " + handBack.in("µs"));
		Routes.Answer answer = mainPlugin.getInstance(Routes.class).getAnswer();
		if (answer == shown)
		{
			return;
		}
		Route route = answer.getRoute();
		List<Transport> teleportsBefore = shown == null || shown.getRoute() == null ? null : teleportsOf(shown.getRoute());
		List<Transport> teleports = route == null ? null : teleportsOf(route);
		shown = answer;
		String words = route == null ? "none: " + answer.getWhyNone() : inWords(route);
		show.accept("Route", words);
		show.accept("Route uses up", route == null ? "nothing" : mainPlugin.getInstance(PlayerReader.class).state()
			.map(player -> usedUpInWords(route, new Supplies(player))).orElse("no player"));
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
	 * On the client thread: asks what the plugin's own search asks, so that the ways to begin it ranked can be shown.
	 * What comes back runs off the client thread, as it may flood.
	 */
	private Optional<Runnable> whatShowsTheNextBest(Injector mainPlugin, BiConsumer<String, String> show, Consumer<String> gameLog,
		List<Transport> teleportsBefore)
	{
		Optional<PlayerState> player = mainPlugin.getInstance(PlayerReader.class).state();
		Optional<Area> area = mainPlugin.getInstance(ClueInHand.class).steps().stream()
			.filter(step -> step.getArea() != null || step.getTile() != null)
			.findFirst()
			.map(WalkCostOverlay::areaOf);
		if (player.isEmpty() || area.isEmpty())
		{
			return Optional.empty();
		}
		Transports transports = mainPlugin.getInstance(Transports.class);
		List<Transports.Usable> teleports = transports.usable(player.get()).stream()
			.filter(usable -> usable.isOnPlayersSpellbook() && usable.getTransport().getStart() == null)
			.collect(Collectors.toList());
		OpenRows rows = transports.openRows(player.get());
		Map<Transport, List<Integer>> toPutOn = transports.toPutOn(player.get());
		Walks walks = mainPlugin.getInstance(Walks.class);
		Routes routes = mainPlugin.getInstance(Routes.class);
		ClueHelperConfig.SaveConsumables saving = mainPlugin.getInstance(ClueHelperConfig.class).saveConsumables();
		Supplies supplies = new Supplies(player.get());
		ToIntFunction<Transport> feeOf = row -> supplies.feeOf(row, saving);
		return Optional.of(() ->
		{
			Optional<WalkCosts> costs = walks.costsTo(area.get(), rows);
			long asked = System.nanoTime();
			RouteSearch.Start start = routes.startOf(player.get().getTile(), teleports, toPutOn, rows);
			show.accept("Route's ways out", start.getWaysOut().size() + " walks to where a teleport works, found in "
				+ (System.nanoTime() - asked) / NANOS_PER_MILLI + " ms");
			List<RouteSearch.FirstMove> ranked = costs.map(reached -> RouteSearch.firstMoves(start, reached, feeOf)).orElse(List.of());
			show.accept("Route's rank", "Save consumables is " + saving + (ranked.isEmpty() ? "" : "; best before anything is counted: "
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
		String stretches = route.getStretches().stream().map(stretch -> inWords(stretch, route)).collect(Collectors.joining("; "));
		return (stretches.isEmpty() ? "here already" : stretches) + "; " + route.ticks() + " ticks in all";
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
