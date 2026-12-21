package com.cluehelper.model;

import java.util.*;
import java.util.stream.*;
import lombok.Value;

/** One way of changing to one spellbook: Spellbook Swap, or the option of a cape. */
@Value
public class SpellbookChange
{
	/** What is clicked and the spellbook picked: "Magic cape: Ancient spellbook". */
	String name;
	Transport.Spellbook gives;
	/** Everything the change asks, with what its spellbook asks of the player. */
	Condition needs;
	/** From the first click until a spell of the new spellbook is taken. */
	int ticks;
	/** The items it spends, each with its count. Null for none. */
	List<Condition.Has> usesUp;
	/** The count it takes a use from. Null for none. */
	Transport.Charge charge;
	/** As a transport's. */
	int fee;
	/** Spellbook Swap: the spellbook goes back after one cast. */
	boolean forOneCast;

	/**
	 * The teleport from anywhere that makes this change and then casts a spell of the spellbook it gives. What the two
	 * spend stays two entries: one entry of both amounts would pass as needs met another way where the player has one.
	 */
	public Transport before(Transport spell)
	{
		List<Condition.Has> spent = Stream.of(usesUp, spell.getUsesUp())
			.filter(Objects::nonNull)
			.flatMap(List::stream)
			.collect(Collectors.toList());
		return new Transport(name + ", then " + spell.getName(), spell.getDestination(), null, spell.getLanding(), null,
			Condition.builder().all(List.of(needs, spell.getNeeds())).build(), null, ticks + spell.getTicksBefore(), spell.getTicks(),
			spent.isEmpty() ? null : spent, charge, fee + spell.getFee());
	}
}
