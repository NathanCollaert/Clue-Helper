package com.cluehelper.travel;

import lombok.Getter;

/**
 * What a flood gives: the cost of the way to its area from every tile it reached, in half ticks, so that a run of
 * one tile costs 1. Never changes once the flood has ended.
 */
public final class WalkCosts
{
	public static final int NOT_REACHED = -1;

	private static final int REGIONS_ACROSS = 256;
	private static final int TILES_ACROSS = REGIONS_ACROSS * 64;
	private static final int PLANES = 4;
	private static final int TILES_OF_A_REGIONS_PLANE = 64 * 64;
	// A cost is kept one higher than it is, so that a tile the flood never touched reads as nought.
	private static final int HIGHEST_COST = 0xFFFF - 1;

	/** Two bytes a tile, in a block for each region and plane the flood touched; null where it touched none. */
	final short[][] costsOfRegionAndPlane = new short[REGIONS_ACROSS * REGIONS_ACROSS * PLANES][];

	@Getter
	int tilesReached;

	public int from(int x, int y, int plane)
	{
		if (x < 0 || y < 0 || x >= TILES_ACROSS || y >= TILES_ACROSS || plane < 0 || plane >= PLANES)
		{
			return NOT_REACHED;
		}
		short[] costs = costsOfRegionAndPlane[block(x, y, plane)];
		return costs == null ? NOT_REACHED : (costs[tileInBlock(x, y)] & 0xFFFF) - 1;
	}

	void set(int x, int y, int plane, int halfTicks)
	{
		if (halfTicks > HIGHEST_COST)
		{
			throw new IllegalStateException("A walk of " + halfTicks + " half ticks does not fit a cost");
		}
		int block = block(x, y, plane);
		if (costsOfRegionAndPlane[block] == null)
		{
			costsOfRegionAndPlane[block] = new short[TILES_OF_A_REGIONS_PLANE];
		}
		int tile = tileInBlock(x, y);
		// A tile can be reached again at a lower cost.
		if (costsOfRegionAndPlane[block][tile] == 0)
		{
			tilesReached++;
		}
		costsOfRegionAndPlane[block][tile] = (short) (halfTicks + 1);
	}

	private static int block(int x, int y, int plane)
	{
		return ((x >> 6) * REGIONS_ACROSS + (y >> 6)) * PLANES + plane;
	}

	private static int tileInBlock(int x, int y)
	{
		return (y & 63) * 64 + (x & 63);
	}
}
