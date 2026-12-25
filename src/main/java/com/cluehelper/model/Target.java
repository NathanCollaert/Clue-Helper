package com.cluehelper.model;

import java.util.List;
import lombok.Builder;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/** The one thing that is clicked, from which every highlight is drawn. */
@Value
@Builder(toBuilder = true)
public class Target
{
	/** Where the act counts. Null where the thing itself says it. */
	Area area;
	/** The item to click: any one of these. Null where no item is clicked. */
	List<Integer> items;
	/** The object to click: any one of these, by the id the scene holds, also where it shows as another. Null for none. */
	List<Integer> objects;
	/** The NPC to click: any one of these. Null for none. */
	List<Integer> npcs;
	/** The south-western tile the object stands on. Null for one that has no fixed place, as in the player's house. */
	WorldPoint at;
	/** The menu's word for the act, as the game has it; for a worn item, `wornOption` where it is not null. */
	String option;
	/** The word for the same act on an item that is worn, where it is another one. */
	String wornOption;
	/** The spell to click, by its name in the spellbook. Null where no spell is cast. */
	String spell;
	/** The minigame to pick in the Grouping list before its teleport button. Null for every other act. */
	String minigame;
	/**
	 * What is picked in what the click opens, a submenu's line, a list's line or a map's button: null where the click
	 * does it. A worn item whose option is the pick itself, as a necklace's, opens nothing.
	 */
	String choice;
}
