package com.cluehelper.campaign;

import static org.junit.Assert.assertEquals;

import com.cluehelper.campaign.Campaign.*;
import com.cluehelper.data.BakedFile;
import com.cluehelper.model.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.runelite.api.gameval.ItemID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

/** Progress that is lost would show only days into the play. */
public class CampaignTest
{
	private static final Filter EVERY_STEP = new Filter(null, null);
	private static final long SEED = 7;
	private static final Kit KIT = new Kit(Map.of(ItemID.LAWRUNE, 100), Map.of(ItemID.SKILLCAPE_CRAFTING, 1), Transport.Spellbook.STANDARD);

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
		new CampaignFile(SEED, List.of(), Map.of(), before.entries(), List.of()).write(path);
		stepByKey.put(addedLater, added);
		Campaign after = campaignOf(CampaignFile.read(path).getOrder());

		assertEquals("the rest did not move", before.entries(),
			after.entries().stream().filter(entry -> !entry.getKey().equals(addedLater)).collect(Collectors.toList()));
		List<Entry> easy = after.entries().stream().filter(entry -> after.tierOf(entry.getKey()) == Tier.EASY).collect(Collectors.toList());
		assertEquals("the new one is the last of its tier", addedLater, easy.get(easy.size() - 1).getKey());
		assertEquals("what was played is not given again", before.stillToPlay(EVERY_STEP).get(0), after.stillToPlay(EVERY_STEP).get(0));
		assertEquals(List.of(), after.stillToPlay(EVERY_STEP).stream().filter(entry -> entry.getKey().equals(played)).collect(Collectors.toList()));
	}

	@Test
	public void aStepThePluginChangedForComesFirstUntilItIsChangedBack()
	{
		Campaign campaign = campaignOf(List.of());
		List<String> keys = campaign.stillToPlay(EVERY_STEP).stream().map(Entry::getKey).collect(Collectors.toList());
		campaign.put(playedAs(Verdict.PASSED, keys.get(0), "same.jsonl"));
		campaign.put(playedAs(Verdict.PASSED, keys.get(1), "changed.jsonl"));
		campaign.put(playedAs(Verdict.FAILED, keys.get(2), "same.jsonl"));
		Function<String, Optional<String>> changed = recording -> Optional.of("another line").filter(words -> recording.equals("changed.jsonl"));

		campaign.putBackWhatChanged(changed, "the build it was played with");
		assertEquals("one that failed waits for another build", List.of(keys.get(1)), putBackIn(campaign));

		campaign.putBackWhatChanged(recording -> Optional.empty(), "another build");
		assertEquals(List.of(keys.get(2)), putBackIn(campaign));
		assertEquals(Verdict.PASSED, campaign.entryOf(keys.get(1)).getVerdict());
	}

	@Test
	public void aSkippedStepIsLeftOutUntilTheCampaignIsReadAgain()
	{
		Campaign campaign = campaignOf(List.of());
		List<Entry> before = campaign.stillToPlay(EVERY_STEP);
		campaign.skip(before.get(0).getKey());

		assertEquals(before.subList(1, before.size()), campaign.stillToPlay(EVERY_STEP));
		assertEquals(before, campaignOf(campaign.entries()).stillToPlay(EVERY_STEP));
	}

	private static Entry playedAs(Verdict verdict, String key, String file)
	{
		return Entry.builder().key(key).verdict(verdict).files(List.of(file)).fingerprint("the build it was played with").build();
	}

	private static List<String> putBackIn(Campaign campaign)
	{
		return campaign.stillToPlay(EVERY_STEP).stream().takeWhile(entry -> entry.getVerdict() == Verdict.PUT_BACK).map(Entry::getKey).collect(Collectors.toList());
	}

	@Test
	public void theKitOfEachTierIsReadBack() throws IOException
	{
		Map<Tier, Kit> kits = Map.of(Tier.EASY, KIT, Tier.MASTER, new Kit(Map.of(), Map.of(ItemID.SKILLCAPE_CRAFTING, 1), Transport.Spellbook.LUNAR));
		Path path = folder.getRoot().toPath().resolve("campaign.json");
		new CampaignFile(SEED, List.of(), kits, List.of(), List.of()).write(path);

		assertEquals(kits, CampaignFile.read(path).getKits());
	}

	@Test
	public void theOneKitOfAnOlderFileIsTheBeginnerOne() throws IOException
	{
		Path path = folder.getRoot().toPath().resolve("campaign.json");
		String order = "'filesInHand': [], 'order': [{'key': '2677', 'verdict': 'PASSED', 'files': ['a.jsonl']}], 'answers': []";
		Files.writeString(path, "{'seed': 7, 'kit': " + RuneLiteAPI.GSON.toJson(KIT) + ", " + order + "}");
		CampaignFile withAKit = CampaignFile.read(path);
		assertEquals(Map.of(Tier.BEGINNER, KIT), withAKit.getKits());
		assertEquals(Verdict.PASSED, withAKit.getOrder().get(0).getVerdict());

		Files.writeString(path, "{'seed': 7, " + order + "}");
		assertEquals(Map.of(), CampaignFile.read(path).getKits());
	}

	private Campaign campaignOf(List<Entry> order)
	{
		return new Campaign(stepByKey, Map.of(), Map.of(), SEED, order);
	}
}
