package com.cluehelper;

import com.cluehelper.data.BakedFile;
import com.cluehelper.travel.CollisionMap;
import com.cluehelper.travel.Walks;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import net.runelite.api.coords.WorldPoint;

/** What the development panel says of the collision map. The plugin keeps its map to itself, so it is read by name. */
final class MapLines
{
	private static final String[] STEP_NAMES = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
	private static final String[] EDGE_NAMES = {"north", "east", "south", "west"};
	private static final int[] EDGES = {CollisionMap.NORTH, CollisionMap.EAST, CollisionMap.SOUTH, CollisionMap.WEST};
	private static final long NANOS_PER_MILLI = 1_000_000;
	private static final long BYTES_PER_MB = 1_000_000;
	private static final int BYTES_OF_AN_ARRAYS_HEAD = 16;
	private static final int BYTES_OF_A_REFERENCE = 4;

	private MapLines()
	{
	}

	/** Reads the baked map once more, to time it: the plugin's own read has passed when the panel starts. */
	static String timedRead()
	{
		long before = System.nanoTime();
		CollisionMap map;
		try (InputStream file = BakedFile.class.getResourceAsStream("collision-map.bin"))
		{
			map = CollisionMap.read(file);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The collision map cannot be read", e);
		}
		long millis = (System.nanoTime() - before) / NANOS_PER_MILLI;
		long[][] wordsOfRegion = (long[][]) fieldOf(map, "wordsOfRegion");
		long regions = Stream.of(wordsOfRegion).filter(Objects::nonNull).count();
		long bytes = BYTES_OF_AN_ARRAYS_HEAD + (long) wordsOfRegion.length * BYTES_OF_A_REFERENCE
			+ Stream.of(wordsOfRegion).filter(Objects::nonNull)
				.mapToLong(words -> BYTES_OF_AN_ARRAYS_HEAD + (long) words.length * Long.BYTES)
				.sum();
		return regions + " regions, read in " + millis + " ms, holds " + bytes / BYTES_PER_MB + " MB";
	}

	static String tileLine(Walks walks, WorldPoint tile)
	{
		CollisionMap map = (CollisionMap) fieldOf(walks, "map");
		if (map == null)
		{
			return "the plugin has no map yet";
		}
		int steps = map.stepsFrom(tile.getX(), tile.getY(), tile.getPlane());
		int walls = map.walls(tile.getX(), tile.getY(), tile.getPlane());
		List<String> stepNames = new ArrayList<>();
		for (int step = 0; step < STEP_NAMES.length; step++)
		{
			if ((steps & 1 << step) != 0)
			{
				stepNames.add(STEP_NAMES[step]);
			}
		}
		List<String> edges = new ArrayList<>();
		for (int edge = 0; edge < EDGES.length; edge++)
		{
			edges.add(EDGE_NAMES[edge] + " " + ((steps & EDGES[edge]) != 0 ? "open" : "closed")
				+ ((walls & EDGES[edge]) != 0 ? " with a wall" : ""));
		}
		return (map.canStandOn(tile.getX(), tile.getY(), tile.getPlane()) ? "can be stood on" : "cannot be stood on")
			+ "; steps " + String.join(" ", stepNames) + "; " + String.join(", ", edges);
	}

	private static Object fieldOf(Object holder, String name)
	{
		try
		{
			Field field = holder.getClass().getDeclaredField(name);
			field.setAccessible(true);
			return field.get(holder);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException(holder.getClass().getSimpleName() + " has no field " + name, e);
		}
	}
}
