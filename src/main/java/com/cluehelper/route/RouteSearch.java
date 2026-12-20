package com.cluehelper.route;

import com.cluehelper.model.*;
import com.cluehelper.travel.*;
import com.cluehelper.travel.Course.Stretch;
import java.util.*;
import java.util.stream.*;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/**
 * Picks the quickest route to a flood's area: the course from where the player stands, or a teleport and the course
 * from its landing. Deep in the Wilderness a teleport may work only after a walk out, and a second one only where the
 * first lands. Past the first landing no further teleport can help, and every ride is in the flood.
 */
public final class RouteSearch
{
	private static final int HALF_TICKS_A_TICK = 2;
	private static final Comparator<FirstMove> QUICKEST_FIRST = Comparator.comparingInt(FirstMove::getHalfTicks)
		.thenComparing(RouteSearch::nameAndDestination);
	/** The teleport to take before another: the quickest to its landing, and of equally quick ones one that spends nothing. */
	private static final Comparator<FirstMove> BEST_BEFORE_ANOTHER = Comparator.comparingInt(FirstMove::getHalfTicks)
		.thenComparing(first -> usesSomethingUp(first.getTeleport().getTransport()))
		.thenComparing(RouteSearch::nameAndDestination);
	private static final Comparator<Route> AMONG_EQUALLY_QUICK = Comparator.comparingLong(RouteSearch::moves)
		.thenComparing(RouteSearch::usesSomethingUp);

	private RouteSearch()
	{
	}

	/** Empty where nothing reaches the area: not on foot from the start and not from any teleport's landing. */
	public static Optional<Route> quickest(Start start, WalkCosts costs)
	{
		List<FirstMove> ranked = firstMoves(start, costs);
		return ranked.stream()
			.takeWhile(first -> first.getHalfTicks() == ranked.get(0).getHalfTicks())
			.map(first -> routeOf(first, start, costs))
			.min(AMONG_EQUALLY_QUICK);
	}

	/**
	 * Every way to begin that reaches the area, the quickest whole route first: on foot, each teleport where it first
	 * works, and each teleport that works only where another lands, after the quickest such other. Equally quick ones
	 * stand by name and destination, so the order never depends on the order of the teleports given.
	 */
	public static List<FirstMove> firstMoves(Start start, WalkCosts costs)
	{
		List<FirstMove> landings = start.getTeleports().stream()
			.flatMap(teleport -> whereItFirstWorks(teleport, start))
			.collect(Collectors.toList());
		Stream<FirstMove> afterAnother = start.getTeleports().stream()
			.filter(second -> second.getWildernessAtMost() < start.getWildernessLevel())
			.flatMap(second -> landings.stream()
				.filter(first -> first.getTakenAtWilderness() > second.getWildernessAtMost()
					&& first.getTeleport().getLandsAtWilderness() <= second.getWildernessAtMost())
				.min(BEST_BEFORE_ANOTHER)
				.map(first -> first.then(second, start.getToPutOn()))
				.stream());
		FirstMove onFoot = new FirstMove(null, null, null, start.getWildernessLevel(), start.getTile(), 0);
		return Stream.concat(Stream.of(onFoot), Stream.concat(landings.stream(), afterAnother))
			.map(first -> first.withTheCourseFrom(costs))
			.filter(first -> first.getHalfTicks() != WalkCosts.NOT_REACHED)
			.sorted(QUICKEST_FIRST)
			.collect(Collectors.toList());
	}

	/** The teleport taken at the start, or after the walk out to its Wilderness level. None where no walk leads there. */
	private static Stream<FirstMove> whereItFirstWorks(Transports.Usable teleport, Start start)
	{
		int level = teleport.getWildernessAtMost();
		FirstMove here = new FirstMove(null, null, null, start.getWildernessLevel(), start.getTile(), 0);
		return level >= start.getWildernessLevel() ? Stream.of(here.then(teleport, start.getToPutOn()))
			: start.getWaysOut().stream()
				.filter(wayOut -> wayOut.getWildernessLevel() == level)
				.map(wayOut -> new FirstMove(wayOut.getWalk(), null, null, level, null, wayOut.getWalk().halfTicks())
					.then(teleport, start.getToPutOn()));
	}

	private static Route routeOf(FirstMove first, Start start, WalkCosts costs)
	{
		List<Stretch> stretches = new ArrayList<>();
		WorldPoint tile = start.getTile();
		if (first.getWalkOut() != null)
		{
			stretches.addAll(first.getWalkOut().getStretches());
			List<WorldPoint> lastTiles = stretches.get(stretches.size() - 1).getTiles();
			tile = lastTiles.get(lastTiles.size() - 1);
		}
		for (Transports.Usable taken : Arrays.asList(first.getTeleportBefore(), first.getTeleport()))
		{
			if (taken != null)
			{
				WorldPoint landing = taken == first.getTeleport() ? first.getLanding() : taken.getTransport().getLanding().aTile();
				stretches.add(new Stretch(List.of(tile, landing), halfTicksOf(taken.getTransport(), Map.of()), taken.getTransport(), List.of()));
				tile = landing;
			}
		}
		stretches.addAll(costs.courseFrom(first.getLanding()).orElseThrow().getStretches());
		Route withNothingPutOn = new Route(stretches, Map.of());
		Map<Transport, List<Integer>> toPutOn = new HashMap<>(start.getToPutOn());
		toPutOn.keySet().retainAll(withNothingPutOn.rows());
		return new Route(stretches, toPutOn);
	}

	/** The teleport's own time, and the tick of putting on what it asks worn. */
	private static int halfTicksOf(Transport teleport, Map<Transport, List<Integer>> toPutOn)
	{
		int ticksToPutOn = toPutOn.containsKey(teleport) ? 1 : 0;
		return (teleport.getTicksBefore() + teleport.getTicks() + ticksToPutOn) * HALF_TICKS_A_TICK;
	}

	private static String nameAndDestination(FirstMove first)
	{
		Transports.Usable teleport = first.getTeleport();
		return teleport == null ? "" : teleport.getTransport().getName() + " " + teleport.getTransport().getDestination();
	}

	private static long moves(Route route)
	{
		return route.getStretches().stream().filter(stretch -> stretch.getMove() != null).count();
	}

	private static boolean usesSomethingUp(Route route)
	{
		return route.rows().stream().anyMatch(RouteSearch::usesSomethingUp);
	}

	private static boolean usesSomethingUp(Transport row)
	{
		return row.isUsesCharge() || row.getUsesUp() != null && !row.getUsesUp().isEmpty();
	}

	/** What the player can begin a route with, as it was judged for where they stand. */
	@Value
	public static class Start
	{
		WorldPoint tile;
		int wildernessLevel;
		/** Every teleport on the player's book that works here or at a shallower Wilderness level. */
		List<Transports.Usable> teleports;
		List<WayOut> waysOut;
		/** For every row open only once something carried is worn: what to put on. */
		Map<Transport, List<Integer>> toPutOn;
	}

	/** The walk from the start to the nearest tile no deeper in the Wilderness than a level. */
	@Value
	public static class WayOut
	{
		Course walk;
		int wildernessLevel;
	}

	/** One way to begin a route. Ranked, it has the whole route's time; before that, the time up to its landing. */
	@Value
	public static class FirstMove
	{
		/** Null where the first teleport is taken at the start, and on foot. */
		Course walkOut;
		/** Null but where the teleport works only at this one's landing. */
		Transports.Usable teleportBefore;
		/** Null for on foot. */
		Transports.Usable teleport;
		/** The Wilderness level the first teleport is taken at. */
		int takenAtWilderness;
		/** Where the course goes on from: the start itself on foot. Null until the course is weighed. */
		WorldPoint landing;
		int halfTicks;

		private FirstMove then(Transports.Usable next, Map<Transport, List<Integer>> toPutOn)
		{
			return new FirstMove(walkOut, teleport, next, takenAtWilderness, null, halfTicks + halfTicksOf(next.getTransport(), toPutOn));
		}

		/** With the tile of the last landing the course is cheapest from, and the course's time added. */
		private FirstMove withTheCourseFrom(WalkCosts costs)
		{
			Stream<WorldPoint> tiles = teleport == null ? Stream.of(landing)
				: teleport.getTransport().getLanding().getRectangles().stream().flatMap(rectangle -> rectangle.tiles());
			return tiles
				.filter(tile -> costs.halfTicksFrom(tile) != WalkCosts.NOT_REACHED)
				.min(Comparator.comparingInt(costs::halfTicksFrom))
				.map(tile -> new FirstMove(walkOut, teleportBefore, teleport, takenAtWilderness, tile, halfTicks + costs.halfTicksFrom(tile)))
				.orElse(new FirstMove(walkOut, teleportBefore, teleport, takenAtWilderness, null, WalkCosts.NOT_REACHED));
		}
	}
}
