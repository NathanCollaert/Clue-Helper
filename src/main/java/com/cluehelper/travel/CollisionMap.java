package com.cluehelper.travel;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.zip.GZIPInputStream;
import lombok.*;

/**
 * Which steps the world allows: for a tile, the neighbours a player can step to and the edges that carry a wall or a
 * door. A plain door is open in the map; one that is a crossing of its own is closed. A tile the map does not hold is
 * blocked. The map never changes once read.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class CollisionMap
{
	/** A step or an edge to the north, as a bit of {@link #stepsFrom} and {@link #walls}. */
	public static final int NORTH = 1;
	public static final int NORTH_EAST = 1 << 1;
	public static final int EAST = 1 << 2;
	public static final int SOUTH_EAST = 1 << 3;
	public static final int SOUTH = 1 << 4;
	public static final int SOUTH_WEST = 1 << 5;
	public static final int WEST = 1 << 6;
	public static final int NORTH_WEST = 1 << 7;

	private static final int REGIONS_ACROSS = 256;
	private static final int TILES_ACROSS = REGIONS_ACROSS * 64;
	// A plane of a region is 64 by 64 tiles of four bits: sixteen tiles a word.
	private static final int WORDS_A_PLANE = 256;
	private static final int NORTH_OPEN = 1;
	private static final int EAST_OPEN = 1 << 1;
	private static final int NORTH_WALL = 1 << 2;
	private static final int EAST_WALL = 1 << 3;

	/** The planes of each region one after another, by the region's x and y as one number; null where there is none. */
	final long[][] wordsOfRegion;

	/**
	 * Reads a map as the bake writes it, gzipped: the number of regions, then for each its x, its y, its number of
	 * planes and 256 words a plane, a tile's four bits being whether its north and its east edge are open and
	 * whether each carries a wall.
	 */
	public static CollisionMap read(InputStream file) throws IOException
	{
		long[][] wordsOfRegion = new long[REGIONS_ACROSS * REGIONS_ACROSS][];
		try (DataInputStream map = new DataInputStream(new GZIPInputStream(file)))
		{
			for (int regionsLeft = map.readInt(); regionsLeft > 0; regionsLeft--)
			{
				int region = map.readUnsignedByte() * REGIONS_ACROSS + map.readUnsignedByte();
				long[] words = new long[map.readUnsignedByte() * WORDS_A_PLANE];
				byte[] bytes = new byte[words.length * Long.BYTES];
				map.readFully(bytes);
				ByteBuffer.wrap(bytes).asLongBuffer().get(words);
				wordsOfRegion[region] = words;
			}
		}
		return new CollisionMap(wordsOfRegion);
	}

	/** The neighbours a step from this tile goes to. A diagonal step needs both ways round its corner open. */
	public int stepsFrom(int x, int y, int plane)
	{
		int west = flags(x - 1, y, plane);
		int south = flags(x, y - 1, plane);
		int southWest = flags(x - 1, y - 1, plane);
		int steps = edges(flags(x, y, plane), south, west, NORTH_OPEN, EAST_OPEN);
		steps |= diagonal(steps, NORTH | EAST, flags(x, y + 1, plane), flags(x + 1, y, plane), NORTH_EAST);
		steps |= diagonal(steps, SOUTH | EAST, south, flags(x + 1, y - 1, plane), SOUTH_EAST);
		steps |= diagonal(steps, SOUTH | WEST, southWest, southWest, SOUTH_WEST);
		steps |= diagonal(steps, NORTH | WEST, flags(x - 1, y + 1, plane), west, NORTH_WEST);
		return steps;
	}

	public boolean canStandOn(int x, int y, int plane)
	{
		return openEdges(x, y, plane) != 0;
	}

	/** The edges of this tile that carry a wall or a door, as {@link #NORTH}, {@link #EAST}, {@link #SOUTH}, {@link #WEST}. */
	public int walls(int x, int y, int plane)
	{
		int own = flags(x, y, plane);
		return edges(own, flags(x, y - 1, plane), flags(x - 1, y, plane), NORTH_WALL, EAST_WALL);
	}

	/** Which of these steps go through a doorway. A diagonal one past a door does too, since it crosses the wall the door is in. */
	int doorways(int steps, int x, int y, int plane)
	{
		// A wall on an edge that is open is a door. A wall's bit is the bit of the step over its edge.
		int straight = steps & walls(x, y, plane);
		return steps & (straight | straight << 1 | straight >> 1 | straight << 7);
	}

	private int openEdges(int x, int y, int plane)
	{
		int own = flags(x, y, plane);
		return edges(own, flags(x, y - 1, plane), flags(x - 1, y, plane), NORTH_OPEN, EAST_OPEN);
	}

	/** A tile holds its north and east edge; its south edge is the north edge of the tile south of it, and so west. */
	private static int edges(int own, int south, int west, int northFlag, int eastFlag)
	{
		return ((own & northFlag) != 0 ? NORTH : 0)
			| ((own & eastFlag) != 0 ? EAST : 0)
			| ((south & northFlag) != 0 ? SOUTH : 0)
			| ((west & eastFlag) != 0 ? WEST : 0);
	}

	/** Each tile holds its own north and east edge, so the edges past the corner are read from two tiles. */
	private static int diagonal(int open, int bothSides, int tileWithTheEastEdge, int tileWithTheNorthEdge, int step)
	{
		boolean bothWaysOpen = (open & bothSides) == bothSides
			&& (tileWithTheEastEdge & EAST_OPEN) != 0 && (tileWithTheNorthEdge & NORTH_OPEN) != 0;
		return bothWaysOpen ? step : 0;
	}

	private int flags(int x, int y, int plane)
	{
		if (x < 0 || y < 0 || x >= TILES_ACROSS || y >= TILES_ACROSS || plane < 0)
		{
			return 0;
		}
		long[] words = wordsOfRegion[(x >> 6) * REGIONS_ACROSS + (y >> 6)];
		int tile = (plane * 64 + (y & 63)) * 64 + (x & 63);
		if (words == null || tile >> 4 >= words.length)
		{
			return 0;
		}
		return (int) (words[tile >> 4] >>> ((tile & 15) << 2)) & 15;
	}
}
