package com.cluehelper.travel;

import com.cluehelper.model.Area;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import net.runelite.api.coords.WorldPoint;

/**
 * One search outward from an area over the collision map, a step a time and with no bound: what the walk to the
 * area costs from every tile that reaches it on foot. It takes long enough to stay off the client thread.
 */
@RequiredArgsConstructor
public final class Flood
{
	// In the order of the bits of CollisionMap.stepsFrom: north first, then clockwise.
	private static final int[] STEP_X = {0, 1, 1, 1, 0, -1, -1, -1};
	private static final int[] STEP_Y = {1, 1, 0, -1, -1, -1, 0, 1};
	private static final int[] SIDES = {CollisionMap.NORTH, CollisionMap.EAST, CollisionMap.SOUTH, CollisionMap.WEST};
	private static final int[] SIDE_X = {0, 1, 0, -1};
	private static final int[] SIDE_Y = {1, 0, -1, 0};
	private static final int BITS_OF_X_OR_Y = 14;
	private static final int HIGHEST_X_OR_Y = (1 << BITS_OF_X_OR_Y) - 1;
	private static final int ROOM_AT_FIRST = 1 << BITS_OF_X_OR_Y;

	final CollisionMap map;

	public WalkCosts to(Area area)
	{
		WalkCosts costs = new WalkCosts();
		// Every reached tile once, in the order it was reached: a tile's neighbours are looked at when its turn comes.
		int[] reached = new int[ROOM_AT_FIRST];
		int reachedCount = 0;
		for (WorldPoint start : startTiles(area))
		{
			costs.set(start.getX(), start.getY(), start.getPlane(), 0);
			reached[reachedCount++] = packed(start.getX(), start.getY(), start.getPlane());
		}
		for (int turn = 0; turn < reachedCount; turn++)
		{
			int x = reached[turn] & HIGHEST_X_OR_Y;
			int y = reached[turn] >> BITS_OF_X_OR_Y & HIGHEST_X_OR_Y;
			int plane = reached[turn] >> 2 * BITS_OF_X_OR_Y;
			int costOfAStepMore = costs.from(x, y, plane) + 1;
			// A step can be taken back the way it came, so the steps from a tile are also the steps to it.
			int steps = map.stepsFrom(x, y, plane);
			for (int step = 0; step < STEP_X.length; step++)
			{
				int fromX = x + STEP_X[step];
				int fromY = y + STEP_Y[step];
				if ((steps & 1 << step) != 0 && costs.from(fromX, fromY, plane) == WalkCosts.NOT_REACHED)
				{
					costs.set(fromX, fromY, plane, costOfAStepMore);
					if (reachedCount == reached.length)
					{
						reached = Arrays.copyOf(reached, reached.length * 2);
					}
					reached[reachedCount++] = packed(fromX, fromY, plane);
				}
			}
		}
		return costs;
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

	private static int packed(int x, int y, int plane)
	{
		return plane << 2 * BITS_OF_X_OR_Y | y << BITS_OF_X_OR_Y | x;
	}
}
