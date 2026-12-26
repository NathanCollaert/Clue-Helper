package com.cluehelper.model;

import java.util.List;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

@Value
public class Step
{
	String key;
	/** Null for a step whose source states no tier. */
	Tier tier;
	Kind kind;
	/** Null for a step that has no one place, or one that stands by a state: its parts then say where. */
	WorldPoint tile;
	/** Where the step's act counts. Null where no source says: the act then counts on the tile. */
	Area area;
	/** What the player must have to do the step. Null for a step that asks nothing. */
	Condition needs;
	/** What is done elsewhere before the step itself, in order. Null for a step done in one place. */
	List<Part> parts;
	/** The step's own acts at its place, in order. Null for a step whose acts are not written yet. */
	List<SubStep> program;
	/** What is left to do once the step is gone, until another clue is read. Null for nothing. */
	Step afterwards;

	@Value
	public static class Part
	{
		Area place;
		/** Null for the place of the step's own act, which is done when the step is gone. */
		Condition done;
		/** Where it does not hold, the part is no place of the step. Null for one that is always asked. */
		Condition onlyWhen;
		/** What is done at the place, in order. Null for a part without acts of its own. */
		List<SubStep> program;
	}

	public enum Kind
	{
		CRYPTIC, ANAGRAM, CIPHER, COORDINATE, EMOTE, MAP, FAIRY_RING, MUSIC, FALO, SKILL_CHALLENGE, HOT_COLD,
		/** No clue: the gear of the one before goes back into its STASH unit. */
		PUT_BACK
	}
}
