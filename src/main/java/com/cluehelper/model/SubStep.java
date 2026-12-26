package com.cluehelper.model;

import java.util.*;
import java.util.stream.Stream;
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

	/** Those whose being gone is what the act waits for. */
	public Stream<Integer> itemsToBeRidOf()
	{
		return Stream.ofNullable(doneWhen).map(Condition::getNone).filter(Objects::nonNull).flatMap(List::stream)
			.map(Condition::getHas).filter(Objects::nonNull).flatMap(gone -> gone.getItems().stream());
	}
}
