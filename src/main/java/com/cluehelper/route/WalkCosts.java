package com.cluehelper.route;

import com.cluehelper.transport.Exit;
import java.util.stream.IntStream;
import lombok.*;
import net.runelite.api.coords.WorldPoint;

/**
 * The walk from one tile to every tile near it, as far as a table walk goes: what the planner's start legs and the
 * guide's arrival checks cost. An {@link Exit} (a cave, a dungeon's ladder) ends the walk at its landing, so a route
 * goes on from that landing's node and the guide can name the exit. Costs are tiles, half-ticks when running.
 * Immutable once built; any thread.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class WalkCosts
{
	public static final int UNREACHED = WalkSearch.UNREACHED;
	/** As far as a walk of the table, so a start partway along one reaches the node it leads to. */
	private static final int MAX_TILES = 200;
	/** A node stands this close to an exit's landing. */
	private static final int BESIDE_TILES = 2;
	/** A wide gate's rows land side by side, a tile apart. */
	private static final int SAME_GATE_TILES = 3;
	/** How far along an exit line from due south its walk may cross it. */
	private static final int EXIT_LINE_TILES = 16;

	final Ground ground;
	final WalkSearch search;

	public static WalkCosts from(Ground ground, WorldPoint start)
	{
		return from(ground, start, MAX_TILES);
	}

	static WalkCosts from(Ground ground, WorldPoint start, int maxTiles)
	{
		WalkSearch search = WalkSearch.endingAtExits(ground, maxTiles);
		search.run(WalkTable.pack(start), WalkSearch.Stop.NEVER);
		return new WalkCosts(ground, search);
	}

	/**
	 * The walk south out of the Wilderness to the exit line at {@code exitY}: to the cheapest of its tiles near where a
	 * walk due south from {@code from} meets it; UNREACHED when the walk reaches none.
	 */
	public int costToExitLine(WorldPoint from, int exitY)
	{
		return IntStream.rangeClosed(-EXIT_LINE_TILES, EXIT_LINE_TILES)
			.map(dx -> search.cost(WalkTable.pack(new WorldPoint(from.getX() + dx, exitY, from.getPlane())))).min().orElse(UNREACHED);
	}

	/** The loaded scene the walk was searched over, its doors open; null when none was. */
	public LoadedScene getScene()
	{
		return ground.getScene();
	}

	/** The walk to the tile, or to the landing of an exit within 2 tiles of it (the exit's node); else UNREACHED. */
	public int cost(WorldPoint tile)
	{
		return tile == null ? UNREACHED : costOf(WalkTable.pack(tile));
	}

	private int costOf(int tile)
	{
		int cost = search.cost(tile);
		if (cost != UNREACHED)
		{
			return cost;
		}
		int landing = exitLandingBy(tile);
		return landing == WalkSearch.NONE ? UNREACHED : search.cost(landing);
	}

	/** The exit a walk to {@code tile} leaves by, when the tile is its landing's node; else null. */
	public Exit exitTo(WorldPoint tile)
	{
		if (tile == null)
		{
			return null;
		}
		int packed = WalkTable.pack(tile);
		if (search.cost(packed) != UNREACHED)
		{
			int via = search.via(packed);
			return ground.exitVia(via);
		}
		int landing = exitLandingBy(packed);
		return landing == WalkSearch.NONE ? null : ground.exit(search.via(landing));
	}

	/**
	 * The first exit a walk to {@code tile} goes through, though it walks on past it (the Heroes' Guild ladder on the way
	 * to the STASH below it); else {@link #exitTo}.
	 */
	public Exit firstExitTo(WorldPoint tile)
	{
		int packed = tile == null ? WalkSearch.NONE : WalkTable.pack(tile);
		if (tile == null || search.cost(packed) == UNREACHED)
		{
			return exitTo(tile);
		}
		Exit first = null;
		for (int at = packed; at != WalkSearch.NONE; at = search.parent(at))
		{
			int via = search.via(at);
			first = ground.isExitRow(via) ? ground.exit(via) : first;
		}
		return first;
	}

	/**
	 * Of the exits like {@code exit} (another tile of the same gate), the one the walk reaches cheapest, the lowest tile of
	 * equal ones; null for none. A route planned through either tile of a wide gate then shows the same one.
	 */
	public Exit cheapestAlike(Exit exit)
	{
		int target = WalkTable.pack(exit.getDestination());
		int best = WalkSearch.NONE;
		for (int landing : search.exitLandings())
		{
			boolean alike = WalkTable.tilesApart(landing, target) <= SAME_GATE_TILES
				&& ground.exit(search.via(landing)).getText().equals(exit.getText());
			if (alike && (best == WalkSearch.NONE || isCheaper(landing, best)))
			{
				best = landing;
			}
		}
		return best == WalkSearch.NONE ? null : ground.exit(search.via(best));
	}

	private boolean isCheaper(int landing, int than)
	{
		int order = Integer.compare(search.cost(landing), search.cost(than));
		return order < 0 || order == 0 && landing < than;
	}

	/**
	 * The walk to a tile by {@code tile}: itself, else a straight neighbour with no wall between (a crate, a fairy
	 * ring), else the nearest within 2 tiles.
	 */
	public int costNear(WorldPoint tile)
	{
		int cost = cost(tile);
		if (cost != UNREACHED)
		{
			return cost;
		}
		int near = ground.nearestBeside(tile, BESIDE_TILES, this::costOf);
		return near == WalkSearch.NONE ? UNREACHED : costOf(near);
	}

	/** The walk to the cheapest tile that reaches the goal: one of its tiles, or one its object is used from. */
	public int cost(WalkGoal goal)
	{
		WorldPoint southWest = goal.getSouthWest();
		int best = UNREACHED;
		for (int x = -1; x <= goal.getSizeX(); x++)
		{
			for (int y = -1; y <= goal.getSizeY(); y++)
			{
				WorldPoint tile = southWest.dx(x).dy(y);
				if (goal.reachedAt(ground, tile.getX(), tile.getY(), tile.getPlane()))
				{
					best = Math.min(best, cost(tile));
				}
			}
		}
		return best;
	}

	public int reachedTiles()
	{
		return search.reachedTiles();
	}

	/** The cheapest reached exit landing within 2 tiles of the packed tile. */
	private int exitLandingBy(int tile)
	{
		int best = WalkSearch.NONE;
		int bestCost = UNREACHED;
		for (int landing : search.exitLandings())
		{
			if (WalkTable.tilesApart(landing, tile) <= BESIDE_TILES && search.cost(landing) < bestCost)
			{
				best = landing;
				bestCost = search.cost(landing);
			}
		}
		return best;
	}
}
