package com.cluehelper.model;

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

	public enum Tier
	{
		BEGINNER, EASY, MEDIUM, HARD, ELITE, MASTER
	}

	public enum Kind
	{
		CRYPTIC, ANAGRAM, CIPHER, COORDINATE, EMOTE, MAP, FAIRY_RING, MUSIC, FALO, SKILL_CHALLENGE, HOT_COLD
	}
}
