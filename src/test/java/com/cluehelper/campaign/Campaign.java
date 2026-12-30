package com.cluehelper.campaign;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.*;
import java.util.*;
import java.util.function.*;
import java.util.stream.*;
import lombok.*;
import net.runelite.api.coords.WorldPoint;

/** The order in which every clue step is played, tier by tier and shuffled within one, and how each went. */
final class Campaign
{
	enum Verdict
	{
		PASSED, FAILED, CANNOT_BE_PLAYED,
		/** To be played again, before those never played. */
		PUT_BACK
	}

	@Value
	@Builder(toBuilder = true)
	static class Entry
	{
		String key;
		/** Null for a step not played yet. */
		Verdict verdict;
		/** Played once with the scroll in hand, and not only as a mock. */
		boolean forReal;
		/** The newest last. */
		@Builder.Default
		List<String> files = List.of();
		String note;
		@Builder.Default
		List<String> flags = List.of();
		/** The plugin's commit it was last played at. */
		String commit;
		/** Of the plugin then: two builds of code that is not committed have one commit. */
		String fingerprint;
		/** What the box held when it was played and holds now, where its recording is why it was put back. */
		String changed;
	}

	/** Null for every tier, or for every type. */
	@Value
	static class Filter
	{
		Tier tier;
		Step.Kind type;
	}

	@Value
	private static class TierOfAStep
	{
		String key;
		Tier tier;
	}

	private final Map<String, Step> stepByKey;
	private final Map<String, Tier> tierOfStepsWithoutOne;
	private final Map<String, String> wordsByKey;
	/** In the order of play. One whose step is gone from the data keeps its place. */
	private final List<Entry> entries;
	/** By key. Not saved, so that they come again once the client is started again. */
	private final Set<String> skipped = new HashSet<>();

	/**
	 * A step the entries do not have joins the end of its tier, and nothing else moves.
	 *
	 * @param wordsByKey what each clue says, for those that say something
	 */
	Campaign(Map<String, Step> stepByKey, Map<String, Tier> tierOfStepsWithoutOne, Map<String, String> wordsByKey, long seed, List<Entry> entries)
	{
		this.stepByKey = stepByKey;
		this.tierOfStepsWithoutOne = tierOfStepsWithoutOne;
		this.wordsByKey = wordsByKey;
		this.entries = new ArrayList<>(entries);
		Random random = new Random(seed);
		for (Tier tier : Tier.values())
		{
			addTheNewOf(tier, random);
		}
	}

	static Campaign read(BakedFile bakedFile, Map<String, Step> stepByKey, CampaignFile saved)
	{
		Map<String, Tier> tiers = bakedFile.load("campaign-tiers", TierOfAStep.class).stream().collect(Collectors.toMap(TierOfAStep::getKey, TierOfAStep::getTier));
		return new Campaign(stepByKey, tiers, ClueWords.byKey(stepByKey.keySet()), saved.getSeed(), saved.getOrder());
	}

	private void addTheNewOf(Tier tier, Random random)
	{
		List<String> known = entries.stream().map(Entry::getKey).collect(Collectors.toList());
		List<Entry> added = stepByKey.keySet().stream()
			.filter(key -> tierOf(key) == tier && !known.contains(key))
			.sorted()
			.map(key -> Entry.builder().key(key).build())
			.collect(Collectors.toList());
		Collections.shuffle(added, random);
		int endOfTheTier = IntStream.range(0, entries.size())
			.filter(place -> isInTheData(entries.get(place)) && tierOf(entries.get(place).getKey()).compareTo(tier) <= 0)
			.max()
			.orElse(-1) + 1;
		entries.addAll(endOfTheTier, added);
	}

	List<Entry> entries()
	{
		return List.copyOf(entries);
	}

	Entry entryOf(String key)
	{
		return entries.stream().filter(entry -> entry.getKey().equals(key)).findFirst().orElseThrow();
	}

	/** In the place of the one with the same key. */
	void put(Entry changed)
	{
		entries.replaceAll(entry -> entry.getKey().equals(changed.getKey()) ? changed : entry);
	}

	/**
	 * Puts back a step that passed once the plugin holds something else in its recording, until it holds the same again,
	 * and one that failed once the plugin is another.
	 *
	 * @param changeIn    what the plugin now does otherwise than in a recording
	 * @param fingerprint of the plugin now
	 */
	void putBackWhatChanged(Function<String, Optional<String>> changeIn, String fingerprint)
	{
		entries.replaceAll(entry -> canBePlayed(entry) ? asItStandsWith(entry, changeIn, fingerprint) : entry);
	}

	private static Entry asItStandsWith(Entry entry, Function<String, Optional<String>> changeIn, String fingerprint)
	{
		if (entry.getVerdict() == Verdict.FAILED && !fingerprint.equals(entry.getFingerprint()))
		{
			return entry.toBuilder().verdict(Verdict.PUT_BACK).build();
		}
		if (entry.getVerdict() != Verdict.PASSED && entry.getChanged() == null)
		{
			return entry;
		}
		String changed = entry.getFiles().stream().map(changeIn).flatMap(Optional::stream).findFirst().orElse(null);
		return entry.toBuilder().verdict(changed == null ? Verdict.PASSED : Verdict.PUT_BACK).changed(changed).build();
	}

	Step stepOf(String key)
	{
		return stepByKey.get(key);
	}

	Tier tierOf(String key)
	{
		return Optional.ofNullable(stepByKey.get(key).getTier()).orElseGet(() -> tierOfStepsWithoutOne.get(key));
	}

	/** What the clue says, or its tile where it says nothing. */
	String wordsOf(String key)
	{
		return wordsByKey.getOrDefault(key, tileInWords(stepByKey.get(key)));
	}

	void skip(String key)
	{
		skipped.add(key);
	}

	void takeUpAgain(String key)
	{
		skipped.remove(key);
	}

	/** And still to play. */
	boolean isSkipped(Entry entry)
	{
		return skipped.contains(entry.getKey()) && (entry.getVerdict() == null || entry.getVerdict() == Verdict.PUT_BACK);
	}

	/** Without those that are skipped. */
	List<Entry> stillToPlay(Filter filter)
	{
		return Stream.<Predicate<Entry>>of(entry -> entry.getVerdict() == Verdict.PUT_BACK, entry -> entry.getVerdict() == null)
			.flatMap(isDue -> passing(filter).filter(isDue).filter(entry -> !isSkipped(entry)))
			.collect(Collectors.toList());
	}

	int count(Filter filter, Predicate<Entry> which)
	{
		return (int) passing(filter).filter(which).count();
	}

	private Stream<Entry> passing(Filter filter)
	{
		return entries.stream()
			.filter(this::canBePlayed)
			.filter(entry -> filter.getTier() == null || tierOf(entry.getKey()) == filter.getTier())
			.filter(entry -> filter.getType() == null || stepOf(entry.getKey()).getKind() == filter.getType());
	}

	/** Not a step without acts, which the plugin does not guide yet. */
	boolean canBePlayed(Entry entry)
	{
		return isInTheData(entry) && stepOf(entry.getKey()).getProgram() != null;
	}

	private boolean isInTheData(Entry entry)
	{
		return stepByKey.containsKey(entry.getKey());
	}

	/** By key, which is the scroll's item id where it has one of its own, the clue's words, its tile, or the lines of its acts. */
	List<Entry> find(String typed)
	{
		String wanted = typed.trim().toLowerCase(Locale.ROOT);
		return entries.stream()
			.filter(this::isInTheData)
			.filter(entry -> textsOf(entry.getKey()).filter(Objects::nonNull).anyMatch(text -> text.toLowerCase(Locale.ROOT).contains(wanted)))
			.collect(Collectors.toList());
	}

	private Stream<String> textsOf(String key)
	{
		Step step = stepOf(key);
		return Stream.concat(Stream.of(key, wordsOf(key), tileInWords(step)),
			actsOf(step).map(act -> act.getLine().replaceAll("[\\[\\]]", "")));
	}

	/** Those of its parts, and then its own. */
	static Stream<SubStep> actsOf(Step step)
	{
		Stream<List<SubStep>> ofItsParts = Stream.ofNullable(step.getParts()).flatMap(List::stream).map(Step.Part::getProgram);
		return Stream.concat(ofItsParts, Stream.ofNullable(step.getProgram())).filter(Objects::nonNull).flatMap(List::stream);
	}

	private static String tileInWords(Step step)
	{
		WorldPoint tile = step.getTile();
		return tile == null ? step.getKey() : tile.getX() + " " + tile.getY() + " " + tile.getPlane();
	}
}
