package com.cluehelper.travel;

import com.cluehelper.data.BakedFile;
import java.io.*;
import java.util.concurrent.ScheduledExecutorService;
import javax.inject.*;

/** What walking is worked out from: the world's collision map, read once. */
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
