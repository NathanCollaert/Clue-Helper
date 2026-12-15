package com.cluehelper.travel;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPOutputStream;

/**
 * A small collision map drawn in rows of characters, north at the top, written in the baked file's form and read as
 * the plugin reads the real one. A tile is every second character of every second row: "." can be stood on, "#"
 * cannot. Between two tiles is their edge: a space is open, "D" is open with a door on it, "x" is closed by what
 * stands on a tile, anything else is closed by a wall.
 *
 * <pre>
 * +-+-+
 * |. .|
 * + +D+
 * |.|.|
 * +-+-+
 * </pre>
 */
final class HandDrawnMap
{
	private static final int REGIONS_ACROSS = 256;
	private static final int WORDS_A_PLANE = 256;
	private static final int NORTH_OPEN = 1;
	private static final int EAST_OPEN = 1 << 1;
	private static final int NORTH_WALL = 1 << 2;
	private static final int EAST_WALL = 1 << 3;

	private HandDrawnMap()
	{
	}

	/** The drawing with its south-west tile at the given tile. */
	static CollisionMap at(int west, int south, int plane, String... rows)
	{
		Map<Integer, long[]> wordsOfRegion = new TreeMap<>();
		int tilesHigh = rows.length / 2;
		int tilesWide = rows[0].length() / 2;
		for (int north = 0; north < tilesHigh; north++)
		{
			for (int east = 0; east < tilesWide; east++)
			{
				int row = 2 * (tilesHigh - 1 - north) + 1;
				int column = 2 * east + 1;
				int flags = flagsOfEdge(rows[row - 1].charAt(column), NORTH_OPEN, NORTH_WALL)
					| flagsOfEdge(rows[row].charAt(column + 1), EAST_OPEN, EAST_WALL);
				int x = west + east;
				int y = south + north;
				long[] words = wordsOfRegion.computeIfAbsent(
					(x >> 6) * REGIONS_ACROSS + (y >> 6), region -> new long[(plane + 1) * WORDS_A_PLANE]);
				int tile = (plane * 64 + (y & 63)) * 64 + (x & 63);
				words[tile >> 4] |= (long) flags << ((tile & 15) << 2);
			}
		}
		try
		{
			return CollisionMap.read(new ByteArrayInputStream(written(wordsOfRegion)));
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The hand-drawn map does not read", e);
		}
	}

	private static int flagsOfEdge(char drawn, int open, int wall)
	{
		return drawn == ' ' ? open : drawn == 'D' ? open | wall : drawn == 'x' ? 0 : wall;
	}

	private static byte[] written(Map<Integer, long[]> wordsOfRegion) throws IOException
	{
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream file = new DataOutputStream(new GZIPOutputStream(bytes)))
		{
			file.writeInt(wordsOfRegion.size());
			for (Map.Entry<Integer, long[]> region : wordsOfRegion.entrySet())
			{
				file.writeByte(region.getKey() / REGIONS_ACROSS);
				file.writeByte(region.getKey() % REGIONS_ACROSS);
				file.writeByte(region.getValue().length / WORDS_A_PLANE);
				for (long word : region.getValue())
				{
					file.writeLong(word);
				}
			}
		}
		return bytes.toByteArray();
	}
}
