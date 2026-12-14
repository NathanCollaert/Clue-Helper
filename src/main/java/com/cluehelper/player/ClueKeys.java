package com.cluehelper.player;

import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.plugins.cluescrolls.clues.*;

/**
 * Finds the key under which a clue's step is baked. A step is keyed by the scroll's own item, else by the clue's
 * words, else by its tile, so those are tried in that order.
 */
public final class ClueKeys
{
	private ClueKeys()
	{
	}

	public static Optional<String> keyOf(ClueScroll clue, Predicate<String> isAStepKey)
	{
		Optional<String> item = itemsOf(clue).map(String::valueOf).filter(isAStepKey).findFirst();
		if (item.isPresent())
		{
			return item;
		}
		Optional<String> text = textsOf(clue).filter(isAStepKey).findFirst();
		return text.isPresent() ? text : tileOf(clue).filter(isAStepKey);
	}

	/** The scroll's items, for the clues whose class tells them. A fairy ring clue's does not. */
	public static Stream<Integer> itemsOf(ClueScroll clue)
	{
		if (clue instanceof CrypticClue)
		{
			return ((CrypticClue) clue).getItemIds().stream();
		}
		if (clue instanceof AnagramClue)
		{
			return Stream.of(((AnagramClue) clue).getItemId());
		}
		if (clue instanceof CipherClue)
		{
			return Stream.of(((CipherClue) clue).getItemId());
		}
		if (clue instanceof CoordinateClue)
		{
			return Stream.of(((CoordinateClue) clue).getItemId());
		}
		if (clue instanceof EmoteClue)
		{
			return Stream.of(((EmoteClue) clue).getItemId());
		}
		if (clue instanceof MapClue)
		{
			return Stream.of(((MapClue) clue).getItemId());
		}
		if (clue instanceof MusicClue)
		{
			return Stream.of(((MusicClue) clue).getItemId());
		}
		return Stream.empty();
	}

	/** The clue's words, for the kinds of clue that have a step keyed by them. */
	private static Stream<String> textsOf(ClueScroll clue)
	{
		if (clue instanceof CrypticClue)
		{
			return Stream.of(((CrypticClue) clue).getText());
		}
		if (clue instanceof AnagramClue)
		{
			// The Clue Scroll plugin's own instance is not offered to another plugin. No anagram keyed by its words
			// asks for it; the bake checks that on every entry.
			return Stream.of(((AnagramClue) clue).getTextProvider().apply(null));
		}
		if (clue instanceof EmoteClue)
		{
			return Stream.of(((EmoteClue) clue).getText());
		}
		if (clue instanceof FairyRingClue)
		{
			return Stream.of(((FairyRingClue) clue).getText());
		}
		if (clue instanceof FaloTheBardClue)
		{
			return Stream.of(((FaloTheBardClue) clue).getText());
		}
		if (clue instanceof HotColdClue)
		{
			return Stream.of(((HotColdClue) clue).getText());
		}
		if (clue instanceof SkillChallengeClue)
		{
			SkillChallengeClue challenge = (SkillChallengeClue) clue;
			return Stream.of(challenge.getChallenge(), challenge.getRawChallenge());
		}
		return Stream.empty();
	}

	private static Optional<String> tileOf(ClueScroll clue)
	{
		if (!(clue instanceof LocationClueScroll))
		{
			return Optional.empty();
		}
		// As for an anagram's words: no step keyed by its tile asks for the Clue Scroll plugin's instance.
		WorldPoint tile = ((LocationClueScroll) clue).getLocation(null);
		return Optional.ofNullable(tile).map(at -> at.getX() + " " + at.getY() + " " + at.getPlane());
	}
}
