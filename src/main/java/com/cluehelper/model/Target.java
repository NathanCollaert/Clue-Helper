package com.cluehelper.model;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.*;
import lombok.Builder;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.util.Text;

/** The one thing that is clicked, from which every highlight is drawn. */
@Value
@Builder(toBuilder = true)
public class Target
{
	private static final Pattern KEY_BEFORE_OR_DOT_AFTER = Pattern.compile("^\\w\\s*:\\s*|\\.$");

	/** Where the act counts. Null where the thing itself says it. */
	Area area;
	/** The item to click where it is carried or worn: any one of these. Null where none is clicked. */
	List<Integer> items;
	/** The item to take from the ground: any one of these. Null for none. */
	List<Integer> groundItems;
	/**
	 * The object to click: any one of these, by the id the scene holds, also where it shows as another. Beside NPCs, what
	 * brings them. Null for none.
	 */
	List<Integer> objects;
	/** The NPC to click: any one of these. Null for none. */
	List<Integer> npcs;
	/** The south-western tile the object stands on. Null for one that has no fixed place, as in the player's house. */
	WorldPoint at;
	/** The menu's word for the act, as the game has it; for a worn item, `wornOption` where it is not null. */
	String option;
	/** The word for the same act where the thing is another: an item that is worn, or another object that does it. */
	String wornOption;
	/** What the worn item's list takes where that is not the carried one's key, empty where the worn item opens none. */
	String wornKey;
	/** The spell to click, by its name in the spellbook. Null where no spell is cast. */
	String spell;
	/** The prayer to activate, by its name in the Prayer tab. Null for every other act. */
	String prayer;
	/** The minigame to pick in the Grouping list before its teleport button. Null for every other act. */
	String minigame;
	/** The track to play in the Music tab, by its name there. Null for every other act. */
	String track;
	/** The emote to perform, by its name in the Emotes tab. Null for every other act. */
	String emote;
	/** The player's own animations while they perform it: any one of these. Null where Uri's coming says that it was done. */
	List<Integer> animations;
	/**
	 * What is picked in what the click opens, a submenu's line, a list's line or a map's button: null where the click
	 * does it. A worn item whose option is the pick itself, as a necklace's, opens nothing. Answers given one after
	 * another stand in their order with " | " between them, and so do the words of one pick that its menu and its list
	 * write differently.
	 */
	String choice;

	public Stream<String> picks()
	{
		return choice == null ? Stream.empty() : Stream.of(choice.split(" \\| "));
	}

	/** The options that do the act or lead to it, the nearest to it first: the pick itself may stand in the thing's own menu. */
	public List<String> wordsOnTheThing()
	{
		return Stream.concat(picks(), Stream.of(wornOption, option).filter(Objects::nonNull)).collect(Collectors.toList());
	}

	public static boolean isAnyOf(String text, List<String> words)
	{
		return words.stream().anyMatch(one -> isTheSame(text, one));
	}

	public static boolean isTheSame(String text, String words)
	{
		return text != null && wordsOf(text).equals(wordsOf(words));
	}

	/** Without colours and capitals, and of "1: Varrock" and "Stay a bit." without the key and the dot. */
	private static String wordsOf(String text)
	{
		return KEY_BEFORE_OR_DOT_AFTER.matcher(Text.standardize(text)).replaceAll("");
	}
}
