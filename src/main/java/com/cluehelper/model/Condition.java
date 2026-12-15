package com.cluehelper.model;

import java.util.List;
import lombok.*;
import net.runelite.api.*;

/** One leaf, or one join over conditions: exactly one field is set. The bake writes no other. */
@Value
@Builder
public class Condition
{
	Level level;
	QuestAt quest;
	Var var;
	Has has;
	Wears wears;
	Empty empty;
	Place place;
	Total total;
	Cooldown cooldown;
	/** The combat level the player has at least. */
	Integer combatLevel;
	/** The name of something that happened and that the plugin remembers. */
	String fact;
	/** The name of a charge that is not known to be used up: an unknown count is taken for a full one. */
	String charged;
	List<Condition> all;
	List<Condition> any;
	List<Condition> none;

	@Value
	public static class Level
	{
		Skill skill;
		int atLeast;
		/** Whether a boosted level counts. */
		boolean boosted;
	}

	@Value
	public static class QuestAt
	{
		/** The quest's id in the game, which stays when the quest is renamed. */
		int quest;
		/** Whether having started it is enough. */
		boolean started;
	}

	@Value
	public static class Var
	{
		/** A varp; a varbit otherwise. */
		boolean varp;
		int id;
		Test test;
		int value;

		public enum Test
		{
			IS, ABOVE, BELOW, HAS_BIT
		}
	}

	@Value
	public static class Has
	{
		/** The item, or every item of the group. */
		List<Integer> items;
		/** Null for one item. */
		String group;
		/** How many, counted over all the items together. */
		int count;
		/** Carried always counts. */
		boolean worn;
		boolean banked;
	}

	@Value
	public static class Wears
	{
		List<Integer> items;
		/** Null for one item. */
		String group;
		/** How many different items of the group are worn. */
		int count;
	}

	/** A worn slot with nothing in it, or free inventory slots. */
	@Value
	public static class Empty
	{
		EquipmentInventorySlot slot;
		int inventorySlots;
	}

	/** One of the three: in an area, no deeper in the Wilderness than a level, on a members' world. */
	@Value
	public static class Place
	{
		Area area;
		Integer wildernessAtMost;
		boolean members;
	}

	@Value
	public static class Total
	{
		/** The levels summed. Empty for the total level. */
		List<Skill> skills;
		int atLeast;
	}

	@Value
	public static class Cooldown
	{
		/** The var that holds the minute it was last used. */
		boolean varp;
		int id;
		int minutes;
	}
}
