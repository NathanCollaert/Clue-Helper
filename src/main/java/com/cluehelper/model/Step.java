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
	/** Null for a step that has no one place. */
	WorldPoint tile;
	/** Where the step's act counts. Null where no source says: the act then counts on the tile. */
	Area area;
	/** What the player must have to do the step. Null for a step that asks nothing. */
	Condition needs;
	/** What is done elsewhere before the step itself, in order. Null for a step done in one place. */
	List<Part> parts;
	/** The step's own acts at its place, in order. Null for a step whose acts are not written yet. */
	List<SubStep> program;

	@Value
	public static class Part
	{
		Area place;
		Condition done;
	}

	public enum Kind
	{
		CRYPTIC, ANAGRAM, CIPHER, COORDINATE, EMOTE, MAP, FAIRY_RING, MUSIC, FALO, SKILL_CHALLENGE, HOT_COLD
	}
}
