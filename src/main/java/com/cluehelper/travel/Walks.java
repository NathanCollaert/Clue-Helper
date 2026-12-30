package com.cluehelper.travel;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Area;
import java.io.*;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.*;
import java.util.stream.*;
import javax.inject.*;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.coords.WorldPoint;

/** The walks of the world, worked out from its collision map, which is read once. */
@Slf4j
@Singleton
public class Walks
{
	private static final String MAP_FILE = "collision-map.bin";
	/**
	 * A route over two places with a bank stop asks at every search for a flood to each place with the rows as they are
	 * and one with the rows the bank opens, and for the one to the banks.
	 */
	private static final int FLOODS_KEPT = 5;

	@Inject
	ScheduledExecutorService executor;

	@Inject
	BakedFile bakedFile;

	/** Null until the map is read. */
	volatile CollisionMap map;

	/** The last floods, the newest first, each with what it was made for. */
	volatile List<Kept> kept = List.of();

	public void load()
	{
		executor.execute(() -> map = readMap());
	}

	/** Taken to be so until the map is read. */
	public boolean canStandOn(WorldPoint tile)
	{
		return map == null || map.canStandOn(tile.getX(), tile.getY(), tile.getPlane());
	}

	/**
	 * What the way to an area costs from every tile that reaches it, on foot and by the rows that are open. The last
	 * answers are kept, and one is given again where the area and every row's yes or no are the same. Anything else is
	 * begun on the thread that asks, and spread on where it is settled further. Both are slow: never to be asked on the
	 * client thread. Nothing until the map is read.
	 */
	public Optional<WalkCosts> costsTo(Area area, OpenRows rows)
	{
		return kept(area, rows, flood -> flood.to(area));
	}

	/** As {@link #costsTo(Area, OpenRows)}, to the cheapest of several ends: see {@link Flood#to(Map)}. */
	public Optional<WalkCosts> costsTo(Map<WorldPoint, Integer> costsToBeginAt, OpenRows rows)
	{
		return kept(costsToBeginAt, rows, flood -> flood.to(costsToBeginAt));
	}

	/** As {@link #costsTo(Area, OpenRows)}, once the map is read, and never kept: the floods a search asks for again stay. */
	public WalkCosts costsOnceTo(Area area, OpenRows rows)
	{
		log.debug("Flood made");
		return new Flood(map, rows).to(area);
	}

	private Optional<WalkCosts> kept(Object madeFor, OpenRows rows, Function<Flood, WalkCosts> make)
	{
		CollisionMap read = map;
		if (read == null)
		{
			return Optional.empty();
		}
		List<Kept> floods = kept;
		Optional<Kept> made = floods.stream()
			.filter(flood -> flood.getMadeFor().equals(madeFor) && flood.getRows().equals(rows))
			.findFirst();
		if (made.isEmpty())
		{
			// Sorting the rows by their tiles takes a while, and a flood over the same rows has done it.
			Flood flood = floods.stream().filter(another -> another.getRows().equals(rows)).map(Kept::getFlood).findFirst()
				.orElseGet(() -> new Flood(read, rows));
			made = Optional.of(new Kept(madeFor, rows, flood, make.apply(flood)));
			log.debug("Flood made");
			kept = Stream.concat(made.stream(), floods.stream()).limit(FLOODS_KEPT).collect(Collectors.toList());
		}
		return made.map(Kept::getCosts);
	}

	/**
	 * The cheapest way from a tile to the nearest tile that will do, on foot and by the rows that are open. As slow as
	 * a flood where no tile near by will do. Nothing until the map is read, or where no tile reached will do.
	 */
	public Optional<Course> courseOut(WorldPoint from, OpenRows rows, Predicate<WorldPoint> willDo)
	{
		CollisionMap read = map;
		return read == null ? Optional.empty() : new Flood(read, rows).from(from, willDo);
	}

	@Value
	private static class Kept
	{
		/** The area, or the ends with the cost each began at. */
		Object madeFor;
		OpenRows rows;
		Flood flood;
		WalkCosts costs;
	}

	private CollisionMap readMap()
	{
		try (InputStream file = BakedFile.class.getResourceAsStream(MAP_FILE))
		{
			if (file == null)
			{
				throw bakedFile.failed(MAP_FILE, null);
			}
			return CollisionMap.read(file);
		}
		catch (IOException e)
		{
			throw bakedFile.failed(MAP_FILE, e);
		}
	}
}
