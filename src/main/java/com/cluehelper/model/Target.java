package com.cluehelper.model;

import java.util.List;
import lombok.Builder;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/** The one thing that is clicked, from which every highlight is drawn. */
@Value
@Builder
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
	/** The menu's word for the act, as the game has it. Null where nothing is clicked. */
	String option;
}
