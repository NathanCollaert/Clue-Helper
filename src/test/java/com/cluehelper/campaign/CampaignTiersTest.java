package com.cluehelper.campaign;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

import com.cluehelper.*;
import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Step;
import com.cluehelper.player.ClueKeys;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

/** No check: it asks the judge for the tiers the baked steps have none for, with -DwriteTheJudgesTiers=true. */
public class CampaignTiersTest
{
	private static final Path TABLE = Path.of("..", "Clue-Helper-Tools", "hand", "campaign-tiers.tsv");

	@Test
	public void writeTheJudgesTiers() throws IOException
	{
		assumeTrue(Boolean.getBoolean("writeTheJudgesTiers"));
		TheJudge judge = TheJudge.onThisPc().orElseThrow();
		Map<String, Step> stepByKey = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.collect(Collectors.toMap(Step::getKey, Function.identity()));
		List<String> rows = new ArrayList<>();
		for (ClueScroll clue : MockClue.everyEntry())
		{
			ClueKeys.keyOf(clue, stepByKey::containsKey)
				.filter(key -> stepByKey.get(key).getTier() == null)
				.ifPresent(key -> rows.add(key + "\t" + judge.tierOf(clue).name().toLowerCase()));
		}
		assertEquals("a row for each step without a tier", stepByKey.values().stream().filter(step -> step.getTier() == null).count(), rows.size());
		List<String> table = new ArrayList<>(List.of(
			"# The tier of each step the baked steps have none for, by which the campaign puts it in its order. Only the plugin's",
			"# development code loads it. Written by the plugin's test CampaignTiersTest with -DwriteTheJudgesTiers=true, from",
			"# " + TheJudge.JAR.getFileName() + ".",
			"#",
			"# step: the step's key. tier: the tier the judge's own step has.",
			"step\ttier"));
		rows.stream().sorted().forEach(table::add);
		Files.write(TABLE, table);
	}
}
