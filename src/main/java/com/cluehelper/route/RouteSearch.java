package com.cluehelper.route;

import com.cluehelper.model.Transport;
import com.cluehelper.travel.Course.Stretch;
import com.cluehelper.travel.WalkCosts;
import java.util.*;
import java.util.stream.*;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/**
 * Picks the quickest route to a flood's area: the course from where the player stands, or one teleport and the course
 * from its landing. No second teleport can help after one that works from anywhere, and every ride is in the flood.
 */
public final class RouteSearch
{
	private static final int HALF_TICKS_A_TICK = 2;
	private static final Comparator<FirstMove> QUICKEST_FIRST = Comparator.comparingInt(FirstMove::getHalfTicks)
		.thenComparing(RouteSearch::nameAndDestination);
	private static final Comparator<Route> AMONG_EQUALLY_QUICK = Comparator.comparingLong(RouteSearch::moves)
		.thenComparing(RouteSearch::usesSomethingUp);

	private RouteSearch()
	{
	}

	/** Empty where nothing reaches the area: not on foot from the start and not from any teleport's landing. */
	public static Optional<Route> quickest(WorldPoint start, List<Transport> teleports, WalkCosts costs)
	{
		List<FirstMove> ranked = firstMoves(start, teleports, costs);
		return ranked.stream()
			.takeWhile(first -> first.getHalfTicks() == ranked.get(0).getHalfTicks())
			.map(first -> routeOf(first, start, costs))
			.min(AMONG_EQUALLY_QUICK);
	}

	/**
	 * Every way to begin that reaches the area, the quickest whole route first: on foot, and each teleport. Equally
	 * quick ones stand by name and destination, so the order never depends on the order of the teleports given.
	 */
	public static List<FirstMove> firstMoves(WorldPoint start, List<Transport> teleports, WalkCosts costs)
	{
		Stream<FirstMove> onFoot = Stream.of(new FirstMove(null, start, costs.halfTicksFrom(start)));
		Stream<FirstMove> byTeleport = teleports.stream().map(teleport -> landed(teleport, costs));
		return Stream.concat(onFoot, byTeleport)
			.filter(first -> first.getHalfTicks() != WalkCosts.NOT_REACHED)
			.sorted(QUICKEST_FIRST)
			.collect(Collectors.toList());
	}

	/** The teleport with the tile of its landing the course is cheapest from. */
	private static FirstMove landed(Transport teleport, WalkCosts costs)
	{
		return teleport.getLanding().getRectangles().stream()
			.flatMap(rectangle -> rectangle.tiles())
			.filter(tile -> costs.halfTicksFrom(tile) != WalkCosts.NOT_REACHED)
			.min(Comparator.comparingInt(costs::halfTicksFrom))
			.map(tile -> new FirstMove(teleport, tile, halfTicksOf(teleport) + costs.halfTicksFrom(tile)))
			.orElse(new FirstMove(teleport, null, WalkCosts.NOT_REACHED));
	}

	private static Route routeOf(FirstMove first, WorldPoint start, WalkCosts costs)
	{
		List<Stretch> stretches = new ArrayList<>();
		if (first.getTeleport() != null)
		{
			stretches.add(new Stretch(List.of(start, first.getLanding()), halfTicksOf(first.getTeleport()), first.getTeleport(), List.of()));
		}
		stretches.addAll(costs.courseFrom(first.getLanding()).orElseThrow().getStretches());
		return new Route(stretches);
	}

	private static int halfTicksOf(Transport teleport)
	{
		return (teleport.getTicksBefore() + teleport.getTicks()) * HALF_TICKS_A_TICK;
	}

	private static String nameAndDestination(FirstMove first)
	{
		Transport teleport = first.getTeleport();
		return teleport == null ? "" : teleport.getName() + " " + teleport.getDestination();
	}

	private static long moves(Route route)
	{
		return route.getStretches().stream().filter(stretch -> stretch.getMove() != null).count();
	}

	private static boolean usesSomethingUp(Route route)
	{
		return !route.usesUp().isEmpty() || route.rows().stream().anyMatch(Transport::isUsesCharge);
	}

	/** One way to begin a route, with the whole route's time. */
	@Value
	public static class FirstMove
	{
		/** Null for on foot. */
		Transport teleport;
		/** Where the course goes on from: the start itself on foot. */
		WorldPoint landing;
		int halfTicks;
	}
}
