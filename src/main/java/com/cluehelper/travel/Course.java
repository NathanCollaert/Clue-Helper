package com.cluehelper.travel;

import com.cluehelper.model.Transport;
import java.util.List;
import lombok.*;
import net.runelite.api.coords.WorldPoint;

/** The cheapest way from a tile to a flood's area, as its tiles in order, cut into walks and moves. */
@Value
public class Course
{
	List<Stretch> stretches;

	public int halfTicks()
	{
		return stretches.stream().mapToInt(Stretch::getHalfTicks).sum();
	}

	/** A walk with the crossings on it, or one move: a ride on a course, a teleport too on a route. */
	@Value
	public static class Stretch
	{
		/** The game lands a teleport up to this many tiles from where its row says. */
		private static final int LANDED_WITHIN = 5;

		/** Every tile stood on, the first and the last too. For a move the tile it is taken at and the one it lands on. */
		@With
		List<WorldPoint> tiles;
		int halfTicks;
		/** Null on a walk. */
		Transport move;
		List<Crossing> crossings;

		public boolean isTeleport()
		{
			return move != null && move.getStart() == null;
		}

		public boolean isTeleportLandingBy(WorldPoint tile)
		{
			return isTeleport() && tiles.get(1).distanceTo(tile) <= LANDED_WITHIN;
		}
	}

	@Value
	public static class Crossing
	{
		Transport row;
		WorldPoint takenAt;
	}
}
