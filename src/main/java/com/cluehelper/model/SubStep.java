package com.cluehelper.model;

import java.util.List;
import lombok.Value;

/** The smallest thing the guide shows and ticks off: one act of a step's program, or one thing to do on a route. */
@Value
public class SubStep
{
	/** What the box says. A name stands in [square brackets] and a key to press in {curly ones}. */
	String line;
	Target target;
	/** Null for the last of a program, which is done when the step is gone. */
	Condition doneWhen;
	/** Where it does not hold, the sub-step is skipped. Null for one that is always asked. */
	Condition onlyWhen;

	/** The one thing a sub-step points at, from which every highlight is drawn. */
	@Value
	public static class Target
	{
		/** Where the act counts. */
		Area area;
		/** The item to click: any one of these. Null where no item is clicked. */
		List<Integer> items;
		/** The menu's word for the act, as the game has it. Null where nothing is clicked. */
		String option;
	}
}
