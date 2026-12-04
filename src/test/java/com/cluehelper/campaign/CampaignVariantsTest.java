package com.cluehelper.campaign;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.cluehelper.Golden;
import com.cluehelper.SpellbookChanges;
import com.cluehelper.player.Loadouts;
import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.route.*;
import com.cluehelper.step.SubStep;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.junit.Test;

/**
 * The 851 recordings hold one account and one set of settings. Each is planned again for another of each (one chosen by
 * the step's key, every one with {@code -Dcluehelper.fullTest=true}): the route must stay sound, and an option taken
 * away must never make it faster nor one given make it slower. Each step is also planned twice for the same answer, and
 * the plans' total search size is held to its baseline.
 */
public class CampaignVariantsTest
{
	private static final boolean FULL = Boolean.getBoolean("cluehelper.fullTest");
	private static final Path CENSUS = Paths.get("src/test/resources/campaign-census.txt");
	private static final Path CENSUS_NOW = Paths.get("build/campaign/census.txt");
	private static final Path LABELS = Paths.get("src/test/resources/campaign-labels.tsv");
	private static final Path LABELS_NOW = Paths.get("build/campaign/labels.tsv");
	private static final double MOST_LABEL_GROWTH = 1.2;
	private static final int LARGEST_SHOWN = 10;
	/** One step in this many is planned twice, chosen by its key. */
	private static final int TWICE_ONE_IN = 8;

	/** A setting changed one way, and whether that gives the planner fewer options or more. */
	private enum SettingsVariant
	{
		WILDERNESS_FLIPPED(settings -> settings.toBuilder().avoidWilderness(!settings.isAvoidWilderness()).build()),
		SWAP_ONLY(settings -> settings.toBuilder().spellbookChanges(SpellbookChanges.SWAP_ONLY).build()),
		NO_BOOK_CHANGES(settings -> settings.toBuilder().spellbookChanges(SpellbookChanges.OFF).build()),
		NO_BANK(settings -> settings.toBuilder().bankEdge(false).build());

		private final UnaryOperator<PlannerSettings> change;

		SettingsVariant(UnaryOperator<PlannerSettings> change)
		{
			this.change = change;
		}

		private boolean givesMoreOptions(PlannerSettings recorded)
		{
			return this == WILDERNESS_FLIPPED && recorded.isAvoidWilderness();
		}
	}

	private final List<String> failures = new ArrayList<>();
	private final Map<String, int[]> census = new TreeMap<>();
	private final Map<String, Integer> labels = new TreeMap<>();

	@Test
	public void variantsKeepEveryRouteSound() throws IOException
	{
		Goldens goldens = Goldens.openForTest();
		CampaignReplay replay = CampaignReplay.load();
		Map<Integer, String> names = goldens.itemNames();
		List<Path> files = goldens.files();
		ReplayProgress progress = new ReplayProgress("variants", files.size());
		int checked = 0;
		for (Path file : files)
		{
			progress.done(++checked);
			CampaignRecording recording = goldens.read(file);
			CampaignReplay.Variant recorded = CampaignReplay.Variant.asRecorded(recording);
			CampaignReplay.Guide base;
			try
			{
				base = replay.guide(recording, file.getParent(), recorded);
			}
			catch (RuntimeException failedAsRecorded)
			{
				continue;
			}
			labels.put(recording.key, base.getPlan().getLabels());
			if (FULL || Math.floorMod(recording.key.hashCode(), TWICE_ONE_IN) == 0)
			{
				checkPlannedTwice(base, replay.guide(recording, file.getParent(), recorded));
			}
			for (SettingsVariant variant : pick(SettingsVariant.values(), recording.key))
			{
				run(recording.key, variant.name(), () -> checkSettings(variant, base,
					replay.guide(recording, file.getParent(), recorded.toBuilder().names(names).settings(variant.change.apply(recorded.getSettings()))
						.banked(variant == SettingsVariant.NO_BANK ? null : recorded.getBanked()).build())));
			}
			for (String loadout : pick(Loadouts.NAMES.toArray(new String[0]), recording.key))
			{
				run(recording.key, loadout, () -> checkLoadout(loadout, replay.guide(recording, file.getParent(), asLoadout(loadout, recorded, names))));
			}
		}
		Golden.assertMatches("variant failures", List.of(), failures, Paths.get("build/campaign/variant-failures.txt"),
			"each is a route the planner should not give: a finding to fix, never a check to loosen");
		assertLabelsWithinBudget();
		if (!FULL)
		{
			Golden.assertMatches("loadout census", Files.readAllLines(CENSUS, StandardCharsets.UTF_8), censusLines(), CENSUS_NOW,
				"read why the counts moved, then copy " + CENSUS_NOW + " over " + CENSUS);
		}
	}

	/** One of {@code all} chosen by the key, the same every run; every one in the full tier. */
	private static <T> List<T> pick(T[] all, String key)
	{
		return FULL ? List.of(all) : List.of(all[Math.floorMod(key.hashCode(), all.length)]);
	}

	private interface Check
	{
		void run() throws IOException;
	}

	private void run(String key, String variant, Check check) throws IOException
	{
		try
		{
			check.run();
		}
		catch (AssertionError | RuntimeException e)
		{
			failures.add(variant + " " + key + ": " + e);
		}
	}

	private void checkPlannedTwice(CampaignReplay.Guide first, CampaignReplay.Guide second)
	{
		String key = first.getKey();
		String once = RouteText.describe(first.getInput(), first.getPlan().getBest()) + " in " + first.getPlan().getLabels() + " labels";
		String twice = RouteText.describe(second.getInput(), second.getPlan().getBest()) + " in " + second.getPlan().getLabels() + " labels";
		if (!once.equals(twice))
		{
			failures.add("planned twice " + key + ": " + once + ", then " + twice);
		}
	}

	private static void checkSettings(SettingsVariant variant, CampaignReplay.Guide base, CampaignReplay.Guide changed)
	{
		Route was = base.getPlan().getBest();
		Route now = changed.getPlan().getBest();
		if (now != null)
		{
			RouteCheck.assertSound(changed.getInput(), changed.getPlan());
			List<Leg.Kind> kinds = now.getLegs().stream().map(Leg::getKind).collect(Collectors.toList());
			assertTrue("a spellbook change with changes off", variant != SettingsVariant.NO_BOOK_CHANGES
				|| !kinds.contains(Leg.Kind.SPELLBOOK_CHANGE) && !kinds.contains(Leg.Kind.SWAP_TELEPORT));
			assertTrue("a spellbook change with Spellbook Swap only", variant != SettingsVariant.SWAP_ONLY || !kinds.contains(Leg.Kind.SPELLBOOK_CHANGE));
			assertTrue("banked with the bank off", variant != SettingsVariant.NO_BANK || !now.isBanked());
		}
		if (was == null || variant == SettingsVariant.NO_BANK && bankBindsTheRoute(base.getInput()))
		{
			return;
		}
		int rankWas = was.getRankHalfTicks();
		int rankNow = now == null ? Integer.MAX_VALUE : now.getRankHalfTicks();
		String ranks = RouteText.describe(base.getInput(), was) + " (" + rankWas + ") became " + RouteText.describe(changed.getInput(), now)
			+ " (" + rankNow + ")";
		assertTrue("more options, slower: " + ranks, !variant.givesMoreOptions(base.getInput().getSettings()) || rankNow <= rankWas);
		assertTrue("fewer options, faster: " + ranks, variant.givesMoreOptions(base.getInput().getSettings()) || rankNow >= rankWas);
	}

	/** With the bank off, what it imposed goes too: items fetched from it, and a carried scroll book kept out of the Wilderness. */
	private static boolean bankBindsTheRoute(PlanInput input)
	{
		boolean keepsBookOut = BookScrolls.staysOut(input.getSettings(), input.getBanked()) && input.getPlayer().carried(BookScrolls.BOOK) > 0;
		return !input.getRequired().getNeeds().isEmpty() || keepsBookOut;
	}

	private void checkLoadout(String loadout, CampaignReplay.Guide guide)
	{
		int[] counts = census.computeIfAbsent(loadout, name -> new int[3]);
		Route best = guide.getPlan().getBest();
		counts[0]++;
		if (best == null)
		{
			return;
		}
		counts[1]++;
		counts[2] += best.isBanked() ? 1 : 0;
		RouteCheck.assertSound(guide.getInput(), guide.getPlan());
		boolean bankSubSteps = guide.getSubSteps().stream().anyMatch(sub -> sub.getKind() == SubStep.Kind.BANK || sub.getKind() == SubStep.Kind.WITHDRAW);
		boolean nothingAtTheOpenBank = best.isOpenBankStart() && best.getWithdraw().isEmpty() && !best.isDepositFirst();
		assertEquals("bank sub-steps on a route that banks: " + Outcome.guideLines(guide.getSubSteps()), best.isBanked() && !nothingAtTheOpenBank,
			bankSubSteps);
	}

	/** The loadout standing where the recording's player stood, with its own bank and STASH units, and a spade. */
	private static CampaignReplay.Variant asLoadout(String name, CampaignReplay.Variant recorded, Map<Integer, String> names)
	{
		Loadouts.Loadout loadout = Loadouts.load(name);
		PlayerSnapshot at = recorded.getPlayer();
		UnaryOperator<PlayerSnapshot> placed = player -> Loadouts.ready(Loadouts.withSpade(player)).toBuilder().position(at.getPosition())
			.wildernessLevel(at.getWildernessLevel()).build();
		PlayerSnapshot banked = loadout.getBankedSnapshot() == null ? null : placed.apply(loadout.getBankedSnapshot());
		return recorded.toBuilder().player(placed.apply(loadout.getCarried())).banked(banked).names(names)
			.filledStashTiers(loadout.getFilledStashTiers()).settings(recorded.getSettings().toBuilder().bankEdge(banked != null).build()).build();
	}

	private List<String> censusLines()
	{
		return census.entrySet().stream().map(row -> row.getKey() + ": " + row.getValue()[0] + " steps, " + row.getValue()[1] + " routed, "
			+ row.getValue()[2] + " banked").collect(Collectors.toList());
	}

	/** Search size stands in for time, which a test machine can't measure fairly: the total may not grow past the budget. */
	private void assertLabelsWithinBudget() throws IOException
	{
		Files.createDirectories(LABELS_NOW.getParent());
		Files.write(LABELS_NOW, labels.entrySet().stream().map(row -> row.getKey() + "\t" + row.getValue()).collect(Collectors.toList()),
			StandardCharsets.UTF_8);
		Map<String, Integer> baseline = new HashMap<>();
		for (String line : Files.readAllLines(LABELS, StandardCharsets.UTF_8))
		{
			String[] row = line.split("\t");
			baseline.put(row[0], Integer.parseInt(row[1]));
		}
		long before = labels.keySet().stream().mapToLong(key -> baseline.getOrDefault(key, labels.get(key))).sum();
		long now = labels.values().stream().mapToLong(Integer::longValue).sum();
		String grown = labels.entrySet().stream().filter(row -> row.getValue() > baseline.getOrDefault(row.getKey(), row.getValue()))
			.sorted(Comparator.comparingInt((Map.Entry<String, Integer> row) -> baseline.getOrDefault(row.getKey(), row.getValue()) - row.getValue()))
			.limit(LARGEST_SHOWN).map(row -> baseline.getOrDefault(row.getKey(), row.getValue()) + " → " + row.getValue() + " " + row.getKey())
			.collect(Collectors.joining("\n"));
		System.out.println("labels " + before + " → " + now + "; most grown:\n" + grown);
		assertTrue("the plans search " + now + " labels, over " + MOST_LABEL_GROWTH + "× the baseline's " + before + "; most grown:\n" + grown
			+ "\nOnce it is meant, copy " + LABELS_NOW + " over " + LABELS, now <= before * MOST_LABEL_GROWTH);
	}
}
