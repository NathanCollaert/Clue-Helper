package com.cluehelper.travel;

import com.cluehelper.model.Area;
import java.util.*;
import java.util.function.*;
import java.util.stream.Collectors;
import lombok.*;
import lombok.experimental.PackagePrivate;
import net.runelite.api.coords.WorldPoint;

/**
 * One search over the collision map and the crossings and rides that are open. From an area backwards it gives what the
 * way to the area costs from every tile that reaches it, spread only as far as the costs are asked to settle. From a
 * tile forwards it stops at the first tile that will do. Either takes long enough to stay off the client thread.
 */
@RequiredArgsConstructor
public final class Flood
{
	// In the order of the bits of CollisionMap.stepsFrom: north first, then clockwise.
	static final int[] STEP_X = {0, 1, 1, 1, 0, -1, -1, -1};
	static final int[] STEP_Y = {1, 1, 0, -1, -1, -1, 0, 1};
	private static final int[] SIDES = {CollisionMap.NORTH, CollisionMap.EAST, CollisionMap.SOUTH, CollisionMap.WEST};
	private static final int[] SIDE_X = {0, 1, 0, -1};
	private static final int[] SIDE_Y = {1, 0, -1, 0};
	private static final int BITS_OF_X_OR_Y = 14;
	private static final int HIGHEST_X_OR_Y = (1 << BITS_OF_X_OR_Y) - 1;
	private static final int NO_TILE = -1;

	final CollisionMap map;
	final OpenRows rows;

	@Getter(value = AccessLevel.PRIVATE, lazy = true)
	private final OpenRows.RowsByTile rowsByLanding = rows.byLanding();

	@Getter(value = AccessLevel.PRIVATE, lazy = true)
	private final OpenRows.RowsByTile rowsByStart = rows.byStart();

	/**
	 * The map cannot tell whether a door stands open, so every doorway costs the tick of opening it. Not final: a
	 * test counts as Shortest Path does, which adds nothing for a door.
	 */
	@PackagePrivate
	int halfTicksOfADoor = 2;

	public WalkCosts to(Area area)
	{
		return to(startTiles(area), Map.of());
	}

	/**
	 * What the way costs to the cheapest of several ends, each tile beginning at a cost of its own: what is still to
	 * come from there. The course from a tile ends on the tile whose own cost it reached.
	 */
	public WalkCosts to(Map<WorldPoint, Integer> costsToBeginAt)
	{
		return to(costsToBeginAt.keySet(), costsToBeginAt);
	}

	private WalkCosts to(Collection<WorldPoint> startTiles, Map<WorldPoint, Integer> costsAboveNought)
	{
		TilesByCost reached = new TilesByCost();
		// The search runs from the area backwards: from a tile to the tiles a step or a row leads to it from.
		WalkCosts costs = new WalkCosts(map, getRowsByStart(), halfTicksOfADoor, costsAboveNought,
			(soFar, upTo) -> spread(soFar, reached, getRowsByLanding(), upTo, tile -> false));
		for (WorldPoint start : startTiles)
		{
			reach(packed(start.getX(), start.getY(), start.getPlane()), costsAboveNought.getOrDefault(start, 0), costs, reached);
		}
		return costs;
	}

	/**
	 * The cheapest way from a tile to the nearest tile that will do, by the cost of the way. Empty where the search
	 * reaches none: it then went over every tile the start reaches.
	 */
	public Optional<Course> from(WorldPoint start, Predicate<WorldPoint> willDo)
	{
		// The costs are counted from the start, so a course is read back to it by the rows' landings.
		WalkCosts costs = new WalkCosts(map, getRowsByLanding(), halfTicksOfADoor, Map.of(), null);
		TilesByCost reached = new TilesByCost();
		reach(packed(start.getX(), start.getY(), start.getPlane()), 0, costs, reached);
		int found = spread(costs, reached, getRowsByStart(), Integer.MAX_VALUE, tile -> willDo.test(unpacked(tile)));
		return found == NO_TILE ? Optional.empty() : Optional.of(costs.courseOutTo(unpacked(found)));
	}

	/**
	 * Takes the tiles in the order of their cost, from where the costs are settled, and reaches on from each by a step
	 * and by the rows found at it, until one is taken that ends the search. Gives that tile, or {@link #NO_TILE} when
	 * every tile up to a cost had its turn.
	 */
	private int spread(WalkCosts costs, TilesByCost reached, OpenRows.RowsByTile rowsByThisEnd, int upTo, IntPredicate endsTheSearch)
	{
		for (int cost = costs.settledTo + 1; cost < reached.costs && cost <= upTo; cost++)
		{
			costs.settledTo = cost;
			for (int turn = 0; turn < reached.countOfCost[cost]; turn++)
			{
				int tile = reached.tilesOfCost[cost][turn];
				// A tile reached again at a lower cost has had its turn there.
				if (costOf(tile, costs) == cost)
				{
					if (endsTheSearch.test(tile))
					{
						return tile;
					}
					reachByAStep(tile, cost, costs, reached);
					for (OpenRows.Link row : rowsByThisEnd.linksAt(tile))
					{
						for (int otherEnd : row.getOtherEndTiles())
						{
							reach(otherEnd, cost + row.getHalfTicks(), costs, reached);
						}
					}
				}
			}
			reached.tilesOfCost[cost] = null;
		}
		if (costs.settledTo + 1 == reached.costs)
		{
			costs.settledTo = WalkCosts.EVERY_COST;
		}
		return NO_TILE;
	}

	private void reachByAStep(int tile, int cost, WalkCosts costs, TilesByCost reached)
	{
		int x = tile & HIGHEST_X_OR_Y;
		int y = tile >> BITS_OF_X_OR_Y & HIGHEST_X_OR_Y;
		int plane = tile >> 2 * BITS_OF_X_OR_Y;
		// A step can be taken back the way it came, so the steps from a tile are also the steps to it.
		int steps = map.stepsFrom(x, y, plane);
		// A wall on an edge that is open is a door. A wall's bit is the bit of the step over its edge.
		int doorways = steps & map.walls(x, y, plane);
		for (int step = 0; step < STEP_X.length; step++)
		{
			if ((steps & 1 << step) != 0)
			{
				int costOfTheStep = (doorways & 1 << step) != 0 ? 1 + halfTicksOfADoor : 1;
				reach(packed(x + STEP_X[step], y + STEP_Y[step], plane), cost + costOfTheStep, costs, reached);
			}
		}
	}

	private void reach(int tile, int cost, WalkCosts costs, TilesByCost reached)
	{
		int costSoFar = costOf(tile, costs);
		if ((costSoFar == WalkCosts.NOT_REACHED || cost < costSoFar) && !rows.closedTiles.test(unpacked(tile)))
		{
			costs.set(tile & HIGHEST_X_OR_Y, tile >> BITS_OF_X_OR_Y & HIGHEST_X_OR_Y, tile >> 2 * BITS_OF_X_OR_Y, cost);
			reached.add(cost, tile);
		}
	}

	private static int costOf(int tile, WalkCosts costs)
	{
		return costs.reachedAt(tile & HIGHEST_X_OR_Y, tile >> BITS_OF_X_OR_Y & HIGHEST_X_OR_Y, tile >> 2 * BITS_OF_X_OR_Y);
	}

	/** The area's tiles a player can stand on. Where there is none, as for a chest's tile, the tiles to act on it from. */
	private List<WorldPoint> startTiles(Area area)
	{
		List<WorldPoint> tiles = area.getRectangles().stream().flatMap(Area.Rectangle::tiles).collect(Collectors.toList());
		List<WorldPoint> toStandOn = tiles.stream()
			.filter(tile -> map.canStandOn(tile.getX(), tile.getY(), tile.getPlane()))
			.collect(Collectors.toList());
		return toStandOn.isEmpty() ? tilesBeside(tiles) : toStandOn;
	}

	/** The tiles a player can stand on next to one of these, with no wall between the two. */
	private List<WorldPoint> tilesBeside(List<WorldPoint> tiles)
	{
		Set<WorldPoint> beside = new LinkedHashSet<>();
		for (WorldPoint tile : tiles)
		{
			for (int side = 0; side < SIDES.length; side++)
			{
				WorldPoint neighbour = tile.dx(SIDE_X[side]).dy(SIDE_Y[side]);
				boolean wallBetween = (map.walls(tile.getX(), tile.getY(), tile.getPlane()) & SIDES[side]) != 0;
				if (!wallBetween && map.canStandOn(neighbour.getX(), neighbour.getY(), neighbour.getPlane()))
				{
					beside.add(neighbour);
				}
			}
		}
		return new ArrayList<>(beside);
	}

	static WorldPoint unpacked(int tile)
	{
		return new WorldPoint(tile & HIGHEST_X_OR_Y, tile >> BITS_OF_X_OR_Y & HIGHEST_X_OR_Y, tile >> 2 * BITS_OF_X_OR_Y);
	}

	static int packed(int x, int y, int plane)
	{
		return plane << 2 * BITS_OF_X_OR_Y | y << BITS_OF_X_OR_Y | x;
	}

	/** The tiles reached, a list for each cost, so the search takes them in the order of their cost. */
	private static final class TilesByCost
	{
		private static final int[] NO_TILES = {};

		int[][] tilesOfCost = new int[64][];
		int[] countOfCost = new int[64];
		int costs;

		void add(int cost, int tile)
		{
			if (cost >= tilesOfCost.length)
			{
				tilesOfCost = Arrays.copyOf(tilesOfCost, Math.max(cost + 1, tilesOfCost.length * 2));
				countOfCost = Arrays.copyOf(countOfCost, tilesOfCost.length);
			}
			int[] tiles = tilesOfCost[cost] == null ? NO_TILES : tilesOfCost[cost];
			if (countOfCost[cost] == tiles.length)
			{
				tiles = Arrays.copyOf(tiles, Math.max(16, tiles.length * 2));
				tilesOfCost[cost] = tiles;
			}
			tiles[countOfCost[cost]++] = tile;
			costs = Math.max(costs, cost + 1);
		}
	}
}
