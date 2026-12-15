package com.cluehelper;

import com.cluehelper.model.Area;
import com.cluehelper.model.Step;
import com.cluehelper.model.Transport;
import com.cluehelper.player.ClueInHand;
import com.cluehelper.player.PlayerReader;
import com.cluehelper.player.PlayerState;
import com.cluehelper.route.Route;
import com.cluehelper.route.RouteSearch;
import com.cluehelper.route.Routes;
import com.cluehelper.travel.Course;
import com.cluehelper.travel.OpenRows;
import com.cluehelper.travel.Transports;
import com.cluehelper.travel.WalkCosts;
import com.cluehelper.travel.Walks;
import com.google.inject.Injector;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import javax.inject.Inject;
import net.runelite.client.callback.ClientThread;

/** The development panel's lines about the route to the first step of the clue in hand. */
class RouteLines
{
	private static final long NANOS_PER_MILLI = 1_000_000;
	private static final long MILLIS_BETWEEN_LOOKS = 2;
	private static final long LONGEST_SEARCH_NANOS = 10_000 * NANOS_PER_MILLI;
	private static final int NEXT_BEST_SHOWN = 3;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ScheduledExecutorService executor;

	@Inject
	private WalkCostOverlay walkCostOverlay;

	/** Has the plugin search, from any thread, and shows what it answered as lines of the panel. */
	void searchAgain(Injector mainPlugin, BiConsumer<String, String> show)
	{
		Routes routes = mainPlugin.getInstance(Routes.class);
		clientThread.invoke(() ->
		{
			Routes.Answer before = routes.getAnswer();
			long asked = System.nanoTime();
			routes.search();
			Optional<Runnable> nextBest = whatShowsTheNextBest(mainPlugin, show);
			executor.execute(() ->
			{
				Routes.Answer answer = waitedFor(routes, before, asked);
				show.accept("Route", answer.getRoute() == null ? "none: " + answer.getWhyNone() : inWords(answer.getRoute()));
				show.accept("Route search took", (System.nanoTime() - asked) / NANOS_PER_MILLI + " ms from the ask to the answer");
				walkCostOverlay.showRoute(Optional.ofNullable(answer.getRoute()));
				nextBest.ifPresentOrElse(Runnable::run, () -> show.accept("Route's next best", "none"));
			});
		});
	}

	private static Routes.Answer waitedFor(Routes routes, Routes.Answer before, long asked)
	{
		while (routes.getAnswer() == before && System.nanoTime() - asked < LONGEST_SEARCH_NANOS)
		{
			try
			{
				Thread.sleep(MILLIS_BETWEEN_LOOKS);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				break;
			}
		}
		return routes.getAnswer();
	}

	/**
	 * On the client thread: asks what the plugin's own search asks, so that the ways to begin it ranked can be shown.
	 * What comes back runs off the client thread, as it may flood.
	 */
	private Optional<Runnable> whatShowsTheNextBest(Injector mainPlugin, BiConsumer<String, String> show)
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
		List<Transport> teleports = transports.usable(player.get()).stream()
			.filter(usable -> usable.isOnPlayersSpellbook() && usable.getTransport().getStart() == null)
			.map(Transports.Usable::getTransport)
			.collect(Collectors.toList());
		OpenRows rows = transports.openRows(player.get());
		Walks walks = mainPlugin.getInstance(Walks.class);
		return Optional.of(() ->
		{
			Optional<WalkCosts> costs = walks.costsTo(area.get(), rows);
			show.accept("Route's next best", costs.map(reached ->
				RouteSearch.firstMoves(player.get().getTile(), teleports, reached).stream()
					.skip(1)
					.limit(NEXT_BEST_SHOWN)
					.map(first -> (first.getTeleport() == null ? "On foot" : named(first.getTeleport())) + ", " + first.getHalfTicks() / 2.0)
					.collect(Collectors.joining("; "))).orElse("no map yet"));
		});
	}

	private static String inWords(Route route)
	{
		String stretches = route.getStretches().stream().map(RouteLines::inWords).collect(Collectors.joining("; "));
		return (stretches.isEmpty() ? "here already" : stretches) + "; " + route.ticks() + " ticks in all";
	}

	private static String inWords(Course.Stretch stretch)
	{
		String crossings = stretch.getCrossings().stream().map(crossing -> crossing.getRow().getName()).collect(Collectors.joining(", "));
		return (stretch.getMove() == null ? "Walk" : named(stretch.getMove())) + ", " + stretch.getHalfTicks() / 2.0 + " ticks"
			+ (crossings.isEmpty() ? "" : " (" + crossings + ")");
	}

	private static String named(Transport move)
	{
		return move.getDestination() == null ? move.getName() : move.getName() + ": " + move.getDestination();
	}
}
