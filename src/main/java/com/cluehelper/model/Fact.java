package com.cluehelper.model;

import java.util.List;
import lombok.Value;

/** Something about the player that the client cannot be asked for, and how the plugin comes to know it. */
@Value
public class Fact
{
	/** The name a condition's fact leaf asks for. */
	String name;
	Kind kind;
	/** What the player does once so that the plugin knows it. */
	String doOnce;
	/** The items it belongs to. Empty for a fact of no item. */
	List<Integer> items;
	/** Words of the line of chat or dialogue that tells it. Null for none. */
	String line;
	/** An unlock: where the trip lands that shows it. Null when any trip with the item shows it. */
	Area landing;
	/** A patch: where the player stands for its varbit to speak of this patch. */
	Area seenIn;
	Integer varbit;
	/** The varbit's value that means yes. */
	Integer value;
	/** A patch: its tree's name in a spirit tree's list of places. */
	String nameInTheMenu;
	/** An unlock: the varbits that show it when one of them leaves 0 while none of the items below is held. */
	List<Integer> shownBy;
	List<Integer> notWhileHeld;
	/** A charge: where other plugins save their count of it. */
	List<SavedCount> countedBy;
	/** A house piece: the objects that show it in the scene, in every form. */
	List<Integer> objects;

	/** The name the walk from the house's entry portal to one of its pieces is remembered by. */
	public static String walkTo(String piece)
	{
		return "walk to " + piece;
	}

	/** A key of another plugin's saved settings that holds a count. */
	@Value
	public static class SavedCount
	{
		String group;
		String key;
	}

	public enum Kind
	{
		/** A count, taken from the plugins that count charges. Not known means charged. */
		CHARGE,
		/** So for good once a line or a trip has shown it. */
		UNLOCK,
		/** So once its line was seen, until the clue in hand is another step. */
		SAID_FOR_THE_STEP,
		/** Read from a varbit that speaks of it only where the player stands. */
		PATCH,
		/** Read from the objects of the player's own house, in the ticks after a way into it. */
		HOUSE_PIECE,
		/** Nothing teaches it yet. */
		NOT_LEARNED
	}
}
