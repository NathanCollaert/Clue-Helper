package com.cluehelper.campaign;

import com.cluehelper.model.Tier;
import com.google.gson.*;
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
	/** Without a tier until one is saved for it. */
	Map<Tier, Kit> kits;
	List<Campaign.Entry> order;
	/** The last one to each ask, the newest last. */
	List<Asks.Answer> answers;

	/** A new one where there is none. One that cannot be read is an error, so that it is never written over. */
	static CampaignFile read(Path path)
	{
		if (Files.notExists(path))
		{
			return new CampaignFile(new Random().nextLong(), List.of(), Map.of(), List.of(), List.of());
		}
		try
		{
			JsonObject saved = GSON.fromJson(Files.readString(path), JsonObject.class);
			if (!saved.has("kits"))
			{
				saved.add("kits", kitsOfAnOlderFile(saved));
			}
			return GSON.fromJson(saved, CampaignFile.class);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The campaign at " + path + " cannot be read", e);
		}
	}

	/** Such a file has one kit at most, saved while the first tier was played. */
	private static JsonObject kitsOfAnOlderFile(JsonObject saved)
	{
		JsonObject kits = new JsonObject();
		if (saved.has("kit"))
		{
			kits.add(Tier.BEGINNER.name(), saved.get("kit"));
		}
		return kits;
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
