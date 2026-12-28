package com.cluehelper.model;

import java.util.*;
import java.util.stream.*;
import lombok.Value;

/** One way of changing to one spellbook: Spellbook Swap, the option of a cape, or an altar's or a person's at a place. */
@Value
public class SpellbookChange
{
	/** What is clicked and the spellbook picked: "Magic cape: Ancient spellbook". */
	String name;
	/** What the guide shows for it, until the player is on its spellbook. */
	SubStep act;
	Transport.Spellbook gives;
	/** Where the change is made. Null for a change that works anywhere. */
	Area start;
	/** Everything the change asks, with what its spellbook asks of the player. */
	Condition needs;
	/** As a transport's: a change in the player's house is made at a piece of it. */
	int walkInsideTheHouse;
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
	 * The move that makes this change and then casts a spell of the spellbook it gives: a teleport from anywhere, or for
	 * a change at a place a ride from there to where the spell lands. The guide shows the two one after the other. What
	 * they spend stays two entries: one entry of both amounts would pass as needs met another way where the player has one.
	 */
	public Transport before(Transport spell)
	{
		List<Condition.Has> spent = Stream.of(usesUp, spell.getUsesUp())
			.filter(Objects::nonNull)
			.flatMap(List::stream)
			.collect(Collectors.toList());
		List<SubStep> acts = Stream.concat(Stream.of(act), spell.acts(spell.getKey()).stream()).collect(Collectors.toList());
		return new Transport(name + ", then " + spell.getName(), spell.getDestination(), spell.getKey(), start, spell.getLanding(), null,
			Condition.builder().all(List.of(needs, spell.getNeeds())).build(), null, walkInsideTheHouse, ticks + spell.getTicksBefore(),
			spell.getTicks(), spent.isEmpty() ? null : spent, charge, fee + spell.getFee(), acts, spell.getTarget());
	}
}
