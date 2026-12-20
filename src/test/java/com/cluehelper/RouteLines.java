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
import com.cluehelper.route.Supplies;
import com.cluehelper.travel.Course;
import com.cluehelper.travel.OpenRows;
import com.cluehelper.travel.Transports;
import com.cluehelper.travel.WalkCosts;
import com.cluehelper.travel.Walks;
import com.google.inject.Injector;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BiConsumer;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import javax.inject.Inject;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;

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

	@Inject
	private ItemManager itemManager;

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
			Optional<Supplies> supplies = mainPlugin.getInstance(PlayerReader.class).state().map(Supplies::new);
			executor.execute(() ->
			{
				Routes.Answer answer = waitedFor(routes, before, asked);
				// An item's name is asked of the client.
				clientThread.invoke(() ->
					show.accept("Route", answer.getRoute() == null ? "none: " + answer.getWhyNone() : inWords(answer.getRoute())));
				show.accept("Route uses up", answer.getRoute() == null || supplies.isEmpty() ? "nothing"
					: usedUpInWords(answer.getRoute(), supplies.get()));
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
