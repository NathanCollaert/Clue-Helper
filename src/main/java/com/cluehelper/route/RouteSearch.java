package com.cluehelper.route;

import com.cluehelper.model.*;
import com.cluehelper.travel.*;
import com.cluehelper.travel.Course.Stretch;
import java.util.*;
import java.util.function.*;
import java.util.stream.*;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/**
 * Picks the quickest route to a flood's area: the course from where the player stands, or a teleport and the course
 * from its landing. Deep in the Wilderness a teleport may work only after a walk out, and a second one only where the
 * first lands. Past the first landing no further teleport can help, and every ride is in the flood. A teleport can
 * carry a fee: it ranks a route and is no part of its time.
 *
 * A route through a bank is the same search three times: from each tile of a bank what the rest of the route costs,
 * with what the bank gives; a flood to the banks in which each tile begins at that cost, so that every tile holds
 * the cost of the whole route through the bank that is best from there; and the way to begin over that flood.
 */
public final class RouteSearch
{
	private static final int HALF_TICKS_A_TICK = 2;
	/** By how much in rank another way to begin has to beat the followed one before it takes its place: 5 ticks. */
	private static final int MARGIN = 10;
	/** How far a flood is spread, in half ticks, before a search first looks at what it reached. */
	private static final int SPREAD_FIRST = 32;
	/** What a route has to rank under where there is none to beat. */
	static final int NO_BOUND = Integer.MAX_VALUE;
	private static final Comparator<FirstMove> BEST_FIRST = Comparator.comparingInt(FirstMove::rank)
		.thenComparing(RouteSearch::nameAndDestination);
	/** The teleport to take before another: the best to its landing, and of equal ones the one that uses up least. */
	private static final Comparator<FirstMove> BEST_BEFORE_ANOTHER = Comparator.comparingInt(FirstMove::rank)
		.thenComparingInt(first -> first.getTeleport().getTransport().getFee())
		.thenComparing(RouteSearch::nameAndDestination);
	private static final Comparator<Route> AMONG_EQUALLY_GOOD = Comparator.comparingLong(RouteSearch::moves)
		.thenComparingInt(RouteSearch::fees);
	private static final Comparator<Rest> BEST_REST_FIRST = Comparator.comparingInt(Rest::rank)
		.thenComparing(rest -> nameAndDestination(rest.getWay()));

	private RouteSearch()
	{
	}

	/**
	 * The route that ranks best: the quickest, once each teleport's fee is added to its time. Empty where nothing
	 * reaches the area: not on foot from the start and not from any teleport's landing.
	 *
	 * A player who follows a route keeps its way to begin while that ranks no more than a margin behind the best, so
	 * the route does not change with every step between two teleports that are nearly as quick.
	 *
	 * @param followed the teleports still to take of the followed route, none for on foot; null where none is followed
	 */
	public static Optional<Route> quickest(Start start, WalkCosts costs, ToIntFunction<Transport> feeOf, List<Transport> followed)
	{
		return bestOf(firstMoves(start, costs, feeOf), followed, first -> routeOf(first, start, costs));
	}

	/**
	 * What the best way on ranks at from each tile of a place on the way: what a flood to that place begins at there.
	 * A tile nothing leads on from is left out.
	 */
	static Map<WorldPoint, Integer> ranksOfTheWayOnFrom(Area place, Function<WorldPoint, Start> startAt, WalkCosts costs,
		ToIntFunction<Transport> feeOf)
	{
		Map<WorldPoint, Integer> rankByTile = new HashMap<>();
		place.getRectangles().stream().flatMap(Area.Rectangle::tiles).forEach(tile ->
			firstMoves(startAt.apply(tile), costs, feeOf).stream().findFirst().ifPresent(best -> rankByTile.put(tile, best.rank())));
		return rankByTile;
	}

	/**
	 * What the rest of a route costs from each tile of the banks: the stop, and of the walk on and the teleports the
	 * way that ranks best with what is taken out for it. The teleports are weighed once for each Wilderness level a
	 * bank stands at: one lands where it lands, whichever tile it is taken on. A tile nothing reaches the area from
	 * has no rest.
	 *
	 * @param startAt for a tile of a bank, what the player can use there once everything owned is carried; no walk out is weighed
	 * @param toTake  for each row only the bank opens: the items to take out for it, each with the need it is for
	 */
	public static Map<WorldPoint, Rest> restsFrom(List<Bank> banks, Function<WorldPoint, Start> startAt, WalkCosts costs,
		Map<Transport, Map<Integer, Condition.Has>> toTake, ToIntFunction<Transport> feeOf)
	{
		Map<Integer, Optional<Rest>> bestByTeleportAtLevel = new HashMap<>();
		Map<WorldPoint, Rest> restByTile = new HashMap<>();
		for (Bank bank : banks)
		{
			bank.getTiles().getRectangles().stream().flatMap(Area.Rectangle::tiles).forEach(tile ->
			{
				Start atTheBank = startAt.apply(tile);
				Optional<Rest> byTeleport = bestByTeleportAtLevel.computeIfAbsent(atTheBank.getWildernessLevel(), level ->
					bestByTeleport(bank, atTheBank, costs, toTake, feeOf));
				// From a tile that is dearer than this on foot the teleport is the better way.
				costs.settleTo(byTeleport.map(Rest::rank).orElse(WalkCosts.EVERY_COST));
				Stream.concat(
						byTeleport.stream().map(best -> new Rest(bank, atTheBank, best.getWay(),
							Route.BankStop.halfTicksToTake(bank, taken(toTake, best.getWay().teleports())))),
						Stream.of(new Rest(bank, atTheBank, onFootFrom(atTheBank).withTheCourseFrom(costs), Route.BankStop.halfTicksToTake(bank, Set.of()))))
					.filter(rest -> rest.getWay().getHalfTicks() != WalkCosts.NOT_REACHED)
					.min(BEST_REST_FIRST)
					.ifPresent(rest -> restByTile.put(tile, rest));
			});
		}
		return restByTile;
	}

	private static Optional<Rest> bestByTeleport(Bank bank, Start atTheBank, WalkCosts costs, Map<Transport, Map<Integer, Condition.Has>> toTake,
		ToIntFunction<Transport> feeOf)
	{
		ToIntFunction<FirstMove> halfTicksOfTheStop = way -> Route.BankStop.halfTicksToTake(bank, taken(toTake, way.teleports()));
		List<FirstMove> byTeleport = waysToBegin(atTheBank, feeOf).stream().filter(way -> way.getTeleport() != null).collect(Collectors.toList());
		return reachedOf(byTeleport, costs, way -> halfTicksOfTheStop.applyAsInt(way) + way.rank(), 0, NO_BOUND).stream()
			.map(way -> new Rest(bank, atTheBank, way, halfTicksOfTheStop.applyAsInt(way)))
			.min(BEST_REST_FIRST);
	}

	/**
	 * The best route that stops at a bank: the way to begin over the flood to the banks, the stop where its course
	 * ends, and the rest from there. Empty where no bank is reached, and where no such route can be finished.
	 *
	 * @param toTheBanks the flood in which each tile of a bank began at the rank of its rest
	 * @param finish     gives a route with a stop that takes nothing out yet what it still lacks, or nothing where it is not worth a stop
	 * @param rankToBeat what a route has to rank under: the flood is spread no further than that asks
	 * @param followed   the teleports still to take before the followed stop; null where no stop is followed
	 */
	public static Optional<Route> throughABank(Start start, WalkCosts toTheBanks, Map<WorldPoint, Rest> restByTile, WalkCosts costsAfterTheStop,
		Function<Route, Optional<Route>> finish, ToIntFunction<Transport> feeOf, int rankToBeat, List<Transport> followed)
	{
		return bestOf(reachedOf(waysToBegin(start, feeOf), toTheBanks, FirstMove::rank, MARGIN, rankToBeat), followed, first ->
		{
			Route toTheBank = routeOf(first, start, toTheBanks);
			WorldPoint tile = toTheBank.getStretches().isEmpty() ? first.getLanding() : lastTileOf(toTheBank.getStretches());
			Rest rest = restByTile.get(tile);
			return rest == null ? null : finish.apply(stopAt(toTheBank, rest, costsAfterTheStop)).orElse(null);
		});
	}

	/**
	 * The route from the bank the player has open where they stand: the stop, with nothing before it, and the rest from
	 * there. It takes nothing out yet.
	 */
	public static Route fromTheOpenBank(Rest rest, WalkCosts costsAfterTheStop)
	{
		return stopAt(new Route(List.of(), Map.of(), null, List.of()), rest, costsAfterTheStop);
	}

	/** The way to a bank, the stop on the rest's tile with nothing to take out yet, and the rest from it. */
	private static Route stopAt(Route toTheBank, Rest rest, WalkCosts costsAfterTheStop)
	{
		Route.BankStop stop = new Route.BankStop(toTheBank.getStretches().size(), rest.getBank(), rest.getAtTheBank().getTile(), List.of(), Map.of());
		return toTheBank.withStop(stop).then(routeOf(rest.getWay(), rest.getAtTheBank(), costsAfterTheStop));
	}

	/**
	 * What a route through a bank has to rank under to be taken, and to be worth a flood: the rank of the route
	 * without a stop, more by the margin where the player follows a stop, less by it where they follow a route with
	 * none. No bound where there is no route without a stop.
	 */
	public static int rankToBeat(Optional<Route> withoutAStop, ToIntFunction<Transport> feeOf, Followed followed)
	{
		if (withoutAStop.isEmpty())
		{
			return NO_BOUND;
		}
		int rank = rankOf(withoutAStop.get(), feeOf, feeOf);
		return followed == null ? rank : followed.isStopStillToMake() ? rank + MARGIN + 1 : rank - MARGIN;
	}

	/** A whole route's time with the fee of each of its teleports: what two routes found apart are told apart by. */
	public static int rankOf(Route route, ToIntFunction<Transport> feeOf, ToIntFunction<Transport> feeAfterTheStop)
	{
		List<Transport> rows = route.rows();
		int rowsBeforeTheStop = rows.size() - route.rowsAfterTheStop().size();
		return route.halfTicks() + IntStream.range(0, rows.size())
			.filter(place -> rows.get(place).getStart() == null)
			.map(place -> (place < rowsBeforeTheStop ? feeOf : feeAfterTheStop).applyAsInt(rows.get(place)))
			.sum();
	}

	/**
	 * The followed way to begin while it ranks no more than the margin behind the best, else of the ways that rank
	 * best the one whose route has the fewest moves. A way whose route comes out null has none.
	 */
	private static Optional<Route> bestOf(List<FirstMove> ranked, List<Transport> followed, Function<FirstMove, Route> routeOf)
	{
		Optional<FirstMove> stillGoodEnough = ranked.stream()
			.filter(first -> first.teleports().equals(followed) && first.rank() <= ranked.get(0).rank() + MARGIN)
			.findFirst();
		return stillGoodEnough.map(routeOf)
			.or(() -> ranked.stream()
				.takeWhile(first -> first.rank() == ranked.get(0).rank())
				.map(routeOf)
				.filter(Objects::nonNull)
				.min(AMONG_EQUALLY_GOOD));
	}

	/** The kinds of item some rows take out. */
	private static Set<Integer> taken(Map<Transport, Map<Integer, Condition.Has>> toTake, List<Transport> rows)
	{
		return rows.stream().flatMap(row -> toTake.getOrDefault(row, Map.of()).keySet().stream()).collect(Collectors.toSet());
	}

	static WorldPoint lastTileOf(List<Stretch> stretches)
	{
		List<WorldPoint> lastTiles = stretches.get(stretches.size() - 1).getTiles();
		return lastTiles.get(lastTiles.size() - 1);
	}

	/**
	 * The ways to begin that reach the area, the whole route that ranks best first: every one that ranks no more than the
	 * margin behind the best, and of the others those the flood was already spread to. Equal ones stand by name and
	 * destination, so the order never depends on the order of the teleports given.
	 */
	public static List<FirstMove> firstMoves(Start start, WalkCosts costs, ToIntFunction<Transport> feeOf)
	{
		return reachedOf(waysToBegin(start, feeOf), costs, FirstMove::rank, MARGIN, NO_BOUND);
	}

	/**
	 * Spreads the flood no further than it takes to know the best of some ways: until each way it has not reached is
	 * sure to rank more than a margin behind the best it has, or, while it has none, to rank no better than a bound.
	 * Gives the ways it reached with their course, the best first.
	 *
	 * @param rankOf what a way ranks at, before its course as after it
	 */
	private static List<FirstMove> reachedOf(List<FirstMove> ways, WalkCosts costs, ToIntFunction<FirstMove> rankOf, int margin, int rankToBeat)
	{
		int spreadTo = SPREAD_FIRST;
		while (true)
		{
			costs.settleTo(spreadTo);
			List<FirstMove> reached = new ArrayList<>();
			List<FirstMove> notReached = new ArrayList<>();
			for (FirstMove way : ways)
			{
				FirstMove whole = way.withTheCourseFrom(costs);
				if (whole.getHalfTicks() == WalkCosts.NOT_REACHED)
				{
					notReached.add(way);
				}
				else
				{
					reached.add(whole);
				}
			}
			int leastBeforeItsCourse = notReached.stream().mapToInt(rankOf).min().orElse(NO_BOUND);
			OptionalInt best = reached.stream().mapToInt(rankOf).min();
			int longestCourseThatMatters = best.isPresent() ? best.getAsInt() + margin - leastBeforeItsCourse
				: Math.min(2 * spreadTo, rankToBeat - leastBeforeItsCourse);
			if (longestCourseThatMatters <= spreadTo || costs.isSettled())
			{
				reached.sort(BEST_FIRST);
				return reached;
			}
			spreadTo = longestCourseThatMatters;
		}
	}

	/**
	 * Every way to begin, up to its last landing: on foot, each teleport where it first works, and each teleport that
	 * works only where another lands, after the best such other.
	 */
	private static List<FirstMove> waysToBegin(Start start, ToIntFunction<Transport> feeOf)
	{
		List<FirstMove> landings = start.getTeleports().stream()
			.flatMap(teleport -> whereItFirstWorks(teleport, start, feeOf))
			.collect(Collectors.toList());
		Stream<FirstMove> afterAnother = start.getTeleports().stream()
			.filter(second -> second.getWildernessAtMost() < start.getWildernessLevel())
			.flatMap(second -> landings.stream()
				.filter(first -> first.getTakenAtWilderness() > second.getWildernessAtMost()
					&& first.getTeleport().getLandsAtWilderness() <= second.getWildernessAtMost())
				.min(BEST_BEFORE_ANOTHER)
				.map(first -> first.then(second, start.getToPutOn(), feeOf))
				.stream());
		return Stream.concat(Stream.of(onFootFrom(start)), Stream.concat(landings.stream(), afterAnother))
			.collect(Collectors.toList());
	}

	/** The teleport taken at the start, or after the walk out to its Wilderness level. None where no walk leads there. */
	private static Stream<FirstMove> whereItFirstWorks(Transports.Usable teleport, Start start, ToIntFunction<Transport> feeOf)
	{
		int level = teleport.getWildernessAtMost();
		return level >= start.getWildernessLevel() ? Stream.of(onFootFrom(start).then(teleport, start.getToPutOn(), feeOf))
			: start.getWaysOut().stream()
				.filter(wayOut -> wayOut.getWildernessLevel() == level)
				.map(wayOut -> new FirstMove(wayOut.getWalk(), null, null, level, null, wayOut.getWalk().halfTicks(), 0)
					.then(teleport, start.getToPutOn(), feeOf));
	}

	private static FirstMove onFootFrom(Start start)
	{
		return new FirstMove(null, null, null, start.getWildernessLevel(), start.getTile(), 0, 0);
	}

	private static Route routeOf(FirstMove first, Start start, WalkCosts costs)
	{
		List<Stretch> stretches = new ArrayList<>();
		WorldPoint tile = start.getTile();
		if (first.getWalkOut() != null)
		{
			stretches.addAll(first.getWalkOut().getStretches());
			tile = lastTileOf(stretches);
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
		Route withNothingPutOn = new Route(stretches, Map.of(), null, List.of());
		Map<Transport, List<Integer>> toPutOn = new HashMap<>(start.getToPutOn());
		toPutOn.keySet().retainAll(withNothingPutOn.rows());
		return new Route(stretches, toPutOn, null, List.of());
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

	/** A stop is a move too: of two routes as good, the one without it is the simpler to follow. */
	private static long moves(Route route)
	{
		return route.getStretches().stream().filter(stretch -> stretch.getMove() != null).count() + (route.getStop() == null ? 0 : 1);
	}

	private static int fees(Route route)
	{
		return route.rows().stream().mapToInt(Transport::getFee).sum();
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

	/** What the player follows of the route they hold. */
	@Value
	public static class Followed
	{
		/** The teleports still to take, none for on foot: those before the stop while it is still to make. */
		List<Transport> teleports;
		/** True until what the held route stops at a bank for is carried, or the player opened a bank and left it at the step. */
		boolean stopStillToMake;
	}

	/** The rest of a route from one tile of a bank: the stop there and the way on. */
	@Value
	public static class Rest
	{
		Bank bank;
		Start atTheBank;
		FirstMove way;
		/** Opening the bank where it is not open, and taking out what the way's teleports ask. What a crossing on its course asks is not known yet. */
		int halfTicksOfTheStop;

		public int rank()
		{
			return halfTicksOfTheStop + way.rank();
		}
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

		/** What its teleports' fees add to its rank. No part of its time. */
		int fee;

		/** What ways to begin are ranked by: the lower the better. */
		public int rank()
		{
			return halfTicks + fee;
		}

		/** Its teleports in the order taken, none on foot: what tells one way to begin from another. */
		public List<Transport> teleports()
		{
			return Stream.of(teleportBefore, teleport)
				.filter(Objects::nonNull)
				.map(Transports.Usable::getTransport)
				.collect(Collectors.toList());
		}

		private FirstMove then(Transports.Usable next, Map<Transport, List<Integer>> toPutOn, ToIntFunction<Transport> feeOf)
		{
			Transport row = next.getTransport();
			return new FirstMove(walkOut, teleport, next, takenAtWilderness, null, halfTicks + halfTicksOf(row, toPutOn), fee + feeOf.applyAsInt(row));
		}

		/** With the tile of the last landing the course is cheapest from, and the course's time added. */
		private FirstMove withTheCourseFrom(WalkCosts costs)
		{
			Stream<WorldPoint> tiles = teleport == null ? Stream.of(landing)
				: teleport.getTransport().getLanding().getRectangles().stream().flatMap(rectangle -> rectangle.tiles());
			return tiles
				.filter(tile -> costs.halfTicksFrom(tile) != WalkCosts.NOT_REACHED)
				.min(Comparator.comparingInt(costs::halfTicksFrom))
				.map(tile -> new FirstMove(walkOut, teleportBefore, teleport, takenAtWilderness, tile, halfTicks + costs.halfTicksFrom(tile), fee))
				.orElse(new FirstMove(walkOut, teleportBefore, teleport, takenAtWilderness, null, WalkCosts.NOT_REACHED, fee));
		}
	}
}
