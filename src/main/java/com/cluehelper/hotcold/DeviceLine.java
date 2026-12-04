package com.cluehelper.hotcold;

import lombok.Value;

/** The strange device's game messages, verbatim as recorded in play. */
@Value
public class DeviceLine
{
	public enum Kind
	{
		READING,
		/** The dig that gives the casket. */
		FOUND
	}

	private static final String READING_START = "The device is ";
	private static final String SHAKING_START = "visibly shaking";
	private static final String FOUND_TEXT = "The strange device cools as you find your treasure.";
	private static final String WARMER_TEXT = "warmer than last time";
	private static final String SAME_TEXT = "the same temperature as last time";
	private static final String COLDER_TEXT = "colder than last time";

	Kind kind;
	Band band;
	/** Null on a step's first reading and on the shaking line. */
	Comparison comparison;

	/**
	 * The device's other lines read as null too: the refusal upstairs and elsewhere (the game's anchor stays on the last
	 * real reading), the hurt line after every master reading, and the feel with no hot/cold step.
	 *
	 * @param text the message without tags; null when it is neither a reading nor the find
	 */
	public static DeviceLine parse(String text)
	{
		if (text == null)
		{
			return null;
		}
		return text.equals(FOUND_TEXT) ? new DeviceLine(Kind.FOUND, null, null) : reading(text);
	}

	private static DeviceLine reading(String text)
	{
		if (!text.startsWith(READING_START))
		{
			return null;
		}
		String rest = text.substring(READING_START.length());
		if (rest.startsWith(SHAKING_START))
		{
			return new DeviceLine(Kind.READING, Band.SHAKING, null);
		}
		int end = rest.indexOf(',');
		Band band = Band.fromClause(end < 0 ? stripPeriod(rest) : rest.substring(0, end));
		if (band == null)
		{
			return null;
		}
		return new DeviceLine(Kind.READING, band, comparison(rest));
	}

	private static Comparison comparison(String rest)
	{
		if (rest.contains(WARMER_TEXT))
		{
			return Comparison.WARMER;
		}
		if (rest.contains(SAME_TEXT))
		{
			return Comparison.SAME;
		}
		return rest.contains(COLDER_TEXT) ? Comparison.COLDER : null;
	}

	private static String stripPeriod(String clause)
	{
		return clause.endsWith(".") ? clause.substring(0, clause.length() - 1) : clause;
	}
}
