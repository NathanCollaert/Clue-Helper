package com.cluehelper.campaign;

import static org.junit.Assert.assertEquals;

import com.cluehelper.campaign.Campaign.*;
import com.cluehelper.data.BakedFile;
import com.cluehelper.model.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

/** Progress that is lost would show only days into the play. */
public class CampaignTest
{
	private static final Filter EVERY_STEP = new Filter(null, null);
	private static final long SEED = 7;

	@Rule
	public final TemporaryFolder folder = new TemporaryFolder();

	private final Map<String, Step> stepByKey = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
		.filter(step -> step.getTier() != null)
		.collect(Collectors.toMap(Step::getKey, Function.identity()));

	@Test
	public void theOrderAndWhatWasPlayedOutliveARestartAndANewStep() throws IOException
	{
		String addedLater = stepByKey.keySet().stream().filter(key -> stepByKey.get(key).getTier() == Tier.EASY).findFirst().orElseThrow();
		Step added = stepByKey.remove(addedLater);
		Campaign before = campaignOf(List.of());
		String played = before.stillToPlay(EVERY_STEP).get(0).getKey();
		before.put(before.entryOf(played).toBuilder().verdict(Verdict.FAILED).files(List.of("a.jsonl")).note("No mark on \"it's\" crate").build());

		Path path = folder.getRoot().toPath().resolve("campaign").resolve("campaign.json");
		new CampaignFile(SEED, List.of(), null, before.entries(), List.of()).write(path);
		stepByKey.put(addedLater, added);
		Campaign after = campaignOf(CampaignFile.read(path).getOrder());

		assertEquals("the rest did not move", before.entries(),
			after.entries().stream().filter(entry -> !entry.getKey().equals(addedLater)).collect(Collectors.toList()));
		List<Entry> easy = after.entries().stream().filter(entry -> after.tierOf(entry.getKey()) == Tier.EASY).collect(Collectors.toList());
		assertEquals("the new one is the last of its tier", addedLater, easy.get(easy.size() - 1).getKey());
		assertEquals("what was played is not given again", before.stillToPlay(EVERY_STEP).get(0), after.stillToPlay(EVERY_STEP).get(0));
		assertEquals(List.of(), after.stillToPlay(EVERY_STEP).stream().filter(entry -> entry.getKey().equals(played)).collect(Collectors.toList()));
	}

	private Campaign campaignOf(List<Entry> order)
	{
		return new Campaign(stepByKey, Map.of(), Map.of(), SEED, order);
	}
}
