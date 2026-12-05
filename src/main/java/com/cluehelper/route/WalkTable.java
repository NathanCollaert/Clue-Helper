package com.cluehelper.route;

import com.cluehelper.BundledData;
import com.cluehelper.transport.*;
import com.google.gson.Gson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
import lombok.*;
import lombok.experimental.FieldDefaults;
import net.runelite.api.coords.WorldPoint;
import static java.util.stream.Collectors.*;

/**
 * Immutable once loaded; any thread. Costs are tiles, which are half-ticks when running. Baked from the walk
 * generator's tables by the test-side {@code WalkLoader}: {@link #JSON} holds the fields Gson reads, {@link #COLUMNS}
 * the transient int columns.
 */
@FieldDefaults(level = AccessLevel.PACKAGE)
public final class WalkTable
{
	public static final int NO_NODE = -1;
	public static final int NO_PATH = -1;
	static final String DIRECTORY = "walk/";
	public static final String JSON = "walk.json";
	public static final String COLUMNS = "columns.bin";
	/** The walk data makes one node of the landings this close together. */
	private static final int EXIT_CLUSTER_TILES = 2;

	WorldPoint[] tiles;
	WorldPoint[] placed;
	int[][] gateSets;
	/** Index = gate id − 1. */
	@Getter
	List<Requirements> gates;
	Map<Integer, List<Bank>> banks;
	Map<Integer, int[]> rowsByOrigin;
	/** The row is an {@link Exit}: it leaves for a far landing (a cave, a dungeon's ladder). */
	boolean[] rowIsExit;
	Map<Long, Exit> exits;
	Map<Long, List<Exit>> rowObjects;
	/** Each row object's id by the packed tiles its rows start from. */
	Map<Integer, Set<Integer>> rowObjectsAt;
	/** The gate of the webs' rows: one passes it by carrying something that slashes. */
	@Getter
	int slashGate;
	/**
	 * By surface Wilderness node, {@link WalkCosts#costToExitLine} to each exit line, by {@link OriginClass} ordinal,
	 * every gate passing; {@link WalkSearch#UNREACHED} past the bake's search.
	 */
	Map<Integer, int[]> exitWalks = Map.of();
	/** The vars the gates read, so the player model keeps them current. */
	@Getter
	List<Integer> watchedVarbits;
	@Getter
	List<Integer> watchedVarps;

	final transient Map<WorldPoint, Integer> byTile = new HashMap<>();
	/** Each node's entries are {@code [entryStart[node], entryStart[node + 1])}. */
	transient int[] entryStart;
	transient int[] entryTo;
	/** The cost when every gate on the path passes. */
	transient int[] entryFull;
	/** 0 when the path uses no gated row; else an index into {@link #gateSet(int)}. */
	transient int[] entryGateSet;
	/** The cost using always-open rows only, or {@link #NO_PATH}; meaningful only for a gated entry. */
	transient int[] entryOpen;
	/**
	 * The cheapest cost passing none of {@link #entryGateSet}'s gates, or {@link #NO_PATH}; kept only when it uses gates
	 * of its own ({@link #entryAlternativeGateSet}) and beats {@link #entryOpen}. A place with two differently gated ways
	 * in stays reachable when the cheaper way's gates fail.
	 */
	transient int[] entryAlternative;
	/** 0 when the entry has no {@link #entryAlternative}; else an index into {@link #gateSet(int)}. */
	transient int[] entryAlternativeGateSet;
	/** The first {@link Exit} row the entry's walk crosses, or −1: a walk from a landing passes the next cave unseen. */
	transient int[] entryExit;
	/** Entries that walk into a node: {@code reverseEntry[i]} for i in {@code [reverseStart[node], reverseStart[node + 1])}. */
	transient int[] reverseStart;
	transient int[] reverseEntry;
	transient int[] entryFrom;
	/** Packed tiles ({@link #pack}). */
	transient int[] rowOrigin;
	/** The packed tile the row lands on. */
	transient int[] rowDest;
	transient int[] rowCost;
	/** 0 for an always-open row, else a gate id. */
	transient int[] rowGate;

	private WalkTable()
	{
	}

	public static WalkTable load(Gson gson) throws IOException
	{
		WalkTable table;
		try (Reader in = new InputStreamReader(BundledData.open(WalkTable.class, DIRECTORY + JSON), StandardCharsets.UTF_8))
		{
			table = gson.fromJson(in, WalkTable.class);
		}
		try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(BundledData.open(WalkTable.class, DIRECTORY + COLUMNS)))))
		{
			table.entryStart = ints(in);
			table.entryTo = ints(in);
			table.entryFull = ints(in);
			table.entryGateSet = ints(in);
			table.entryOpen = ints(in);
			table.entryAlternative = ints(in);
			table.entryAlternativeGateSet = ints(in);
			table.entryExit = ints(in);
			table.reverseStart = ints(in);
			table.reverseEntry = ints(in);
			table.entryFrom = ints(in);
			table.rowOrigin = ints(in);
			table.rowDest = ints(in);
			table.rowCost = ints(in);
			table.rowGate = ints(in);
		}
		for (int node = 0; node < table.tiles.length; node++)
		{
			table.byTile.putIfAbsent(table.tiles[node], node);
		}
		return table;
	}

	private static int[] ints(DataInputStream in) throws IOException
	{
		int[] column = new int[in.readInt()];
		for (int i = 0; i < column.length; i++)
		{
			column[i] = in.readInt();
		}
		return column;
	}

	public int nodeCount()
	{
		return tiles.length;
	}

	public WorldPoint tile(int node)
	{
		return tiles[node];
	}

	/** The walkable tile the node snaps to; null when none is within 2 tiles. */
	public WorldPoint placed(int node)
	{
		return placed[node];
	}

	public int node(WorldPoint tile)
	{
		return tile == null ? NO_NODE : byTile.getOrDefault(tile, NO_NODE);
	}

	public int gateSetCount()
	{
		return gateSets.length;
	}

	/** Gate ids (1-based) used by entries with this gate set (1-based). */
	public int[] gateSet(int set)
	{
		return gateSets[set - 1];
	}

	public List<Bank> banks(int node)
	{
		return banks.getOrDefault(node, List.of());
	}

	/** Where each bank is, whatever it asks of the player. */
	public List<WorldPoint> bankTiles()
	{
		return banks.keySet().stream().map(this::tile).collect(toUnmodifiableList());
	}

	public int rowCount()
	{
		return rowOrigin.length;
	}

	public WorldPoint rowOrigin(int row)
	{
		return unpack(rowOrigin[row]);
	}

	public WorldPoint rowDest(int row)
	{
		return unpack(rowDest[row]);
	}

	/** The rows that start on the packed tile ({@link #pack}). */
	int[] rowsFrom(int tile)
	{
		return rowsByOrigin.getOrDefault(tile, IntList.EMPTY);
	}

	/** The first exit the walk from node {@code from} to node {@code to} crosses; null for none, or no such entry. */
	public Exit entryExit(int from, int to)
	{
		for (int e = entryStart[from]; e < entryStart[from + 1]; e++)
		{
			if (entryTo[e] == to)
			{
				return entryExit[e] < 0 ? null : exits.get(exitKey(rowOrigin[entryExit[e]], rowDest[entryExit[e]]));
			}
		}
		return null;
	}

	/**
	 * The exits a walk of the table crosses, in order: an exit lands on a node, whose walk on to {@code to} crosses the
	 * next (a cave, then a crevasse inside it).
	 */
	public List<Exit> entryExits(int from, int to)
	{
		List<Exit> crossed = new ArrayList<>();
		for (Exit exit = entryExit(from, to); exit != null && !crossed.contains(exit); )
		{
			crossed.add(exit);
			int landing = nodeBy(exit.getDestination());
			exit = landing == NO_NODE || landing == to ? null : entryExit(landing, to);
		}
		return List.copyOf(crossed);
	}

	/** The node an exit's landing became: one per landings within 2 tiles of each other. */
	private int nodeBy(WorldPoint landing)
	{
		for (int dx = -EXIT_CLUSTER_TILES; dx <= EXIT_CLUSTER_TILES; dx++)
		{
			for (int dy = -EXIT_CLUSTER_TILES; dy <= EXIT_CLUSTER_TILES; dy++)
			{
				int node = node(landing.dx(dx).dy(dy));
				if (node != NO_NODE)
				{
					return node;
				}
			}
		}
		return NO_NODE;
	}

	/** Null unless the row from {@code origin} to {@code destination} is an {@link Exit}. */
	public Exit exit(WorldPoint origin, WorldPoint destination)
	{
		return exits.get(exitKey(origin, destination));
	}

	/**
	 * The objects a row from {@code origin} to {@code destination} is taken through (a ladder, a door); empty for none.
	 * Several rows can join the same tiles: the Observatory's climb is both its grapple's rocks and its rope.
	 */
	public List<Exit> rowObjects(WorldPoint origin, WorldPoint destination)
	{
		return rowObjects.getOrDefault(exitKey(origin, destination), List.of());
	}

	/** A row starts by {@code tile} (on it or next to it) through the object: the same id elsewhere says nothing. */
	public boolean isRowObjectAt(int objectId, WorldPoint tile)
	{
		for (int dx = -1; dx <= 1; dx++)
		{
			for (int dy = -1; dy <= 1; dy++)
			{
				if (rowObjectsAt.getOrDefault(pack(tile.dx(dx).dy(dy)), Set.of()).contains(objectId))
				{
					return true;
				}
			}
		}
		return false;
	}

	private static long exitKey(WorldPoint origin, WorldPoint destination)
	{
		return exitKey(pack(origin), pack(destination));
	}

	static long exitKey(int origin, int destination)
	{
		return (long) origin << 32 | destination & 0xFFFFFFFFL;
	}

	static int pack(WorldPoint tile)
	{
		return pack(tile.getX(), tile.getY(), tile.getPlane());
	}

	static int pack(int x, int y, int plane)
	{
		return plane << 28 | y << 14 | x;
	}

	static WorldPoint unpack(int packed)
	{
		return new WorldPoint(x(packed), y(packed), plane(packed));
	}

	static int x(int packed)
	{
		return packed & 0x3FFF;
	}

	static int y(int packed)
	{
		return packed >>> 14 & 0x3FFF;
	}

	static int plane(int packed)
	{
		return packed >>> 28;
	}

	/** Steps apart, diagonals counting as one, between two packed tiles on one floor; {@code MAX_VALUE} across floors. */
	static int tilesApart(int from, int to)
	{
		return plane(from) != plane(to) ? Integer.MAX_VALUE : Math.max(Math.abs(x(from) - x(to)), Math.abs(y(from) - y(to)));
	}
}
