package com.cluehelper.campaign;

import com.google.gson.Gson;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import lombok.Value;
import net.runelite.http.api.RuneLiteAPI;

/** How far the campaign is, as it is kept in the recordings repository. */
@Value
class CampaignFile
{
	static final Path PATH = Path.of("..", "Clue-Helper-Recordings", "campaign", "campaign.json");
	/** A line for each field, so that a commit shows which step changed. */
	private static final Gson GSON = RuneLiteAPI.GSON.newBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	long seed;
	/** The files of the step in hand: broken off where the client was closed before it ended. */
	List<String> filesInHand;
	/** Null until one is saved. */
	Kit kit;
	List<Campaign.Entry> order;
	/** The last one to each ask, the newest last. */
	List<Asks.Answer> answers;

	/** A new one where there is none. One that cannot be read is an error, so that it is never written over. */
	static CampaignFile read(Path path)
	{
		if (Files.notExists(path))
		{
			return new CampaignFile(new Random().nextLong(), List.of(), null, List.of(), List.of());
		}
		try
		{
			return GSON.fromJson(Files.readString(path), CampaignFile.class);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The campaign at " + path + " cannot be read", e);
		}
	}

	/** Whole or not at all, also where the client is closed meanwhile. */
	void write(Path path)
	{
		Path unfinished = path.resolveSibling(path.getFileName() + ".new");
		try
		{
			Files.createDirectories(path.getParent());
			Files.writeString(unfinished, GSON.toJson(this));
			Files.move(unfinished, path, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The campaign cannot be written to " + path, e);
		}
	}
}
