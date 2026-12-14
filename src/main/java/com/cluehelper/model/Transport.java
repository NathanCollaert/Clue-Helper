package com.cluehelper.model;

import java.util.List;
import lombok.Value;

/** A teleport or a ride: one way of moving that is not walking. */
@Value
public class Transport
{
	/** What is clicked, as the game words it: "Games necklace". */
	String name;
	/** The place as the game's list names it: "Burthorpe". Null for a transport with one place. */
	String destination;
	/** Where it is used from; for a stop of a network, where that stop is boarded. Null for anywhere. */
	Area start;
	Area landing;
	/** Null for most. A stop of a network is reached from the start of every other stop of that network. */
	String network;
	/** Null for a transport that asks nothing. */
	Condition needs;
	/** The book a spell is cast from. Null for what is no spell: a route may change book for a spell. */
	Spellbook spellbook;
	/** From the first click to the click that commits: a menu, a list, a dialled code. */
	int ticksBefore;
	/** From the click that commits until the player can act at the landing. */
	int ticks;
	/** The items it spends, each with its count. Null for none. */
	List<Condition.Has> usesUp;
	/** Whether it spends a charge of the item it is used from. */
	boolean usesCharge;

	public enum Spellbook
	{
		STANDARD, ANCIENT, LUNAR, ARCEUUS
	}
}
