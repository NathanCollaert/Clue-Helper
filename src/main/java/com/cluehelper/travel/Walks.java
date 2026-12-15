package com.cluehelper.travel;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Area;
import java.io.*;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import javax.inject.*;
import lombok.Value;

/** The walks of the world, worked out from its collision map, which is read once. */
@Singleton
public class Walks
{
	private static final String MAP_FILE = "collision-map.bin";

	@Inject
	ScheduledExecutorService executor;

	/** Null until the map is read. */
	volatile CollisionMap map;

	/** The last flood, with what it was made for. Null until one is made. */
	volatile Kept last;

	public void load()
	{
		executor.execute(() -> map = readMap());
	}

	/**
	 * What the way to an area costs from every tile that reaches it, on foot and by the rows that are open. The last
	 * answer is kept and given again while the area and every row's yes or no are the same. Anything else is worked out
	 * on the thread that asks, and slow: never to be asked on the client thread. Nothing until the map is read.
	 */
	public Optional<WalkCosts> costsTo(Area area, OpenRows rows)
	{
		CollisionMap read = map;
		if (read == null)
		{
			return Optional.empty();
		}
		Kept kept = last;
		if (kept == null || !kept.getArea().equals(area) || !kept.getRows().equals(rows))
		{
			kept = new Kept(area, rows, new Flood(read, rows).to(area));
			last = kept;
		}
		return Optional.of(kept.getCosts());
	}

	@Value
	private static class Kept
	{
		Area area;
		OpenRows rows;
		WalkCosts costs;
	}

	private static CollisionMap readMap()
	{
		try (InputStream file = BakedFile.class.getResourceAsStream(MAP_FILE))
		{
			if (file == null)
			{
				throw new IllegalStateException("Baked file " + MAP_FILE + " is missing");
			}
			return CollisionMap.read(file);
		}
		catch (IOException e)
		{
			throw new IllegalStateException("Baked file " + MAP_FILE + " cannot be read", e);
		}
	}
}
