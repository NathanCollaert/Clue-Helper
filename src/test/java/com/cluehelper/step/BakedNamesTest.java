package com.cluehelper.step;

import static org.junit.Assert.assertEquals;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * A name RuneLite renames (a quest, a prayer) reads as null, or throws only once a player reaches the step: Gson drops an
 * unknown enum name, and the gear bonus and quest names are looked up at play.
 */
public class BakedNamesTest
{
	private static final Gson GSON = new Gson();

	@Test
	public void everyGearBonusAndWaivingQuestResolves()
	{
		List<String> failures = new ArrayList<>();
		for (Map.Entry<String, StepIndex.Entry> step : StepIndex.read(GSON).getSteps().entrySet())
		{
			try
			{
				step.getValue().getGear().forEach(StepIndex.Gear::getBonus);
				step.getValue().getRequires().forEach(need -> need.isWaivedBy(quest -> true));
			}
			catch (IllegalArgumentException e)
			{
				failures.add(step.getKey() + ": " + e.getMessage());
			}
		}
		assertEquals("", String.join("\n", failures));
	}

	@Test
	public void everyBakedValueSurvivesReading() throws IOException
	{
		String baked;
		try (InputStream in = StepIndex.class.getResourceAsStream("steps.json"))
		{
			baked = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		List<String> lost = new ArrayList<>();
		collectLost("", new JsonParser().parse(baked), GSON.toJsonTree(GSON.fromJson(baked, StepIndex.class)), lost);
		assertEquals("baked values Gson reads as null or drops", List.of(), lost);
	}

	private static void collectLost(String path, JsonElement baked, JsonElement read, List<String> lost)
	{
		if (read == null || read.isJsonNull())
		{
			lost.add(path);
		}
		else if (baked.isJsonObject())
		{
			baked.getAsJsonObject().entrySet().stream().filter(member -> !member.getValue().isJsonNull())
				.forEach(member -> collectLost(path + "." + member.getKey(), member.getValue(), read.getAsJsonObject().get(member.getKey()), lost));
		}
		else if (baked.isJsonArray() && read.isJsonObject())
		{
			collectLostPairs(path, baked.getAsJsonArray(), read.getAsJsonObject().size(), lost);
		}
		else if (baked.isJsonArray())
		{
			JsonArray readArray = read.getAsJsonArray();
			for (int i = 0; i < baked.getAsJsonArray().size(); i++)
			{
				collectLost(path + "[" + i + "]", baked.getAsJsonArray().get(i), i < readArray.size() ? readArray.get(i) : null, lost);
			}
		}
	}

	/** A map not keyed by text is baked as {@code [key, value]} pairs, and reads back as a map. */
	private static void collectLostPairs(String path, JsonArray pairs, int entriesRead, List<String> lost)
	{
		if (pairs.size() != entriesRead)
		{
			lost.add(path + ": " + pairs.size() + " pairs, " + entriesRead + " read");
		}
	}
}
