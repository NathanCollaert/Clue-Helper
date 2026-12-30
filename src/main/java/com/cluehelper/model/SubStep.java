package com.cluehelper.model;

import java.util.*;
import java.util.regex.*;
import java.util.stream.Stream;
import lombok.Value;

/** The smallest thing the guide shows and ticks off: one act of a step's program, or one thing to do on a route. */
@Value
public class SubStep
{
	private static final Pattern KEY_AT_THE_END = Pattern.compile(" - \\{(.+)}$");

	/** What the box says. A name stands in [square brackets] and a key to press in {curly ones}. */
	String line;
	Target target;
	/** Null for the last of a program, which is done when the step is gone. */
	Condition doneWhen;
	/** Where it does not hold, the sub-step is skipped. Null for one that is always asked. */
	Condition onlyWhen;

	/** What is pressed for the pick once the click opened its list. Null for none, and for a code that is dialled. */
	public String hotkey()
	{
		Matcher key = KEY_AT_THE_END.matcher(line);
		return key.find() && !key.group(1).equals(target.getChoice()) ? key.group(1) : null;
	}

	/** Those whose being gone is what the act waits for. */
	public Stream<Integer> itemsToBeRidOf()
	{
		return Stream.ofNullable(doneWhen).map(Condition::getNone).filter(Objects::nonNull).flatMap(List::stream)
			.map(Condition::getHas).filter(Objects::nonNull).flatMap(gone -> gone.getItems().stream());
	}
}
