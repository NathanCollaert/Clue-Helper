package com.cluehelper.campaign;

import com.cluehelper.model.*;
import lombok.Value;

/** One thing the player is asked to look at: what to click, and what should be seen then. */
@Value
class Ask
{
	enum Ride
	{
		/** Shown at that one step, at any step of a kind, or where the route has something. */
		STEP, ANY, WAY,
		/** Shown with the scroll in hand alone. */
		REAL,
		/** Shown while the campaign is paused. */
		SITTING,
		/** Never shown. */
		RECORDING, COVERED, FLAG, GAP, NOT_SETTLED
	}

	String id;
	String clicks;
	String seen;
	Ride rides;
	/** Null where it rides on more than one step. */
	String step;
	/** Null for every tier, or for every type. */
	Tier tier;
	Step.Kind type;
	/** A part of a line of the step, what the route has, or which sitting. Null for a step of any lines. */
	String words;
	/** What must be there first. Null for nothing. */
	String needs;
	/** Why it is never shown. Null for one that is. */
	String why;

	boolean isAsked()
	{
		return why == null;
	}
}
