package com.cluehelper.travel;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Area;
import java.io.*;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import javax.inject.*;

/** The walks of the world, worked out from its collision map, which is read once. */
@Singleton
public class Walks
{
	private static final String MAP_FILE = "collision-map.bin";

	@Inject
	ScheduledExecutorService executor;

	/** Null until the map is read. */
	volatile CollisionMap map;

	public void load()
	{
		executor.execute(() -> map = readMap());
	}

	/**
	 * What the walk to an area costs from every tile that reaches it on foot. Worked out on the thread that asks, and
	 * slow: never to be asked on the client thread. Nothing until the map is read.
	 */
	public Optional<WalkCosts> costsTo(Area area)
	{
		return Optional.ofNullable(map).map(read -> new Flood(read).to(area));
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
