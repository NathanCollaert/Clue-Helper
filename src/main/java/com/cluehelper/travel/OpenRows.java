package com.cluehelper.travel;

import com.cluehelper.model.*;
import java.util.*;
import java.util.function.Predicate;
import lombok.*;

/**
 * The yes or no of every crossing and ride for a player at one moment: what a flood follows besides the map. Two of
 * these are equal when every row has the same answer.
 */
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class OpenRows
{
	private static final Way[] NO_WAYS = {};

	final List<Transport> rows;

	/** The yes of each row, by its place among the rows. */
	@EqualsAndHashCode.Include
	final BitSet open;

	/** Asks about every row once, in the order given. */
	public static OpenRows of(List<Transport> rows, Predicate<Transport> isOpen)
	{
		BitSet open = new BitSet();
		for (int place = 0; place < rows.size(); place++)
		{
			open.set(place, isOpen.test(rows.get(place)));
		}
		return new OpenRows(rows, open);
	}

	/** The open rows by the tile each lands on. It takes a while to make, which is the flood's time to spend. */
	ByLanding byLanding()
	{
		SortedMap<Integer, List<Way>> waysByLandingTile = new TreeMap<>();
		Map<String, List<Transport>> stopsByNetwork = new HashMap<>();
		for (int place = open.nextSetBit(0); place >= 0; place = open.nextSetBit(place + 1))
		{
			Transport row = rows.get(place);
			if (row.getNetwork() == null)
			{
				addWay(waysByLandingTile, row, tilesOf(row.getStart()));
			}
			else
			{
				stopsByNetwork.computeIfAbsent(row.getNetwork(), network -> new ArrayList<>()).add(row);
			}
		}
		for (List<Transport> stops : stopsByNetwork.values())
		{
			for (Transport stop : stops)
			{
				// A stop is reached from where every other stop of its network is boarded, and never from itself.
				addWay(waysByLandingTile, stop, stops.stream()
					.filter(other -> other != stop)
					.flatMapToInt(other -> Arrays.stream(tilesOf(other.getStart())))
					.toArray());
			}
		}
		return new ByLanding(
			waysByLandingTile.keySet().stream().mapToInt(Integer::intValue).toArray(),
			waysByLandingTile.values().stream().map(ways -> ways.toArray(NO_WAYS)).toArray(Way[][]::new));
	}

	private static void addWay(SortedMap<Integer, List<Way>> waysByLandingTile, Transport row, int[] startTiles)
	{
		Way way = new Way(startTiles, 2 * (row.getTicksBefore() + row.getTicks()));
		for (int landingTile : tilesOf(row.getLanding()))
		{
			waysByLandingTile.computeIfAbsent(landingTile, tile -> new ArrayList<>()).add(way);
		}
	}

	private static int[] tilesOf(Area area)
	{
		return area.getRectangles().stream()
			.flatMap(Area.Rectangle::tiles)
			.mapToInt(tile -> Flood.packed(tile.getX(), tile.getY(), tile.getPlane()))
			.toArray();
	}

	@Value
	static class ByLanding
	{
		/** In rising order, so a tile is found by halving. */
		int[] landingTiles;
		Way[][] waysOfLandingTile;

		/** The ways that end on a tile, each with the tiles it is taken from. */
		Way[] waysLandingOn(int packedTile)
		{
			int found = Arrays.binarySearch(landingTiles, packedTile);
			return found < 0 ? NO_WAYS : waysOfLandingTile[found];
		}
	}

	@Value
	static class Way
	{
		int[] startTiles;
		int halfTicks;
	}
}
