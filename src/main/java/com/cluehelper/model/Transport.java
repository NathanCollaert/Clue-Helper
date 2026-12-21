package com.cluehelper.model;

import java.util.*;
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
	/** The charge it spends of the item it is used from. Null for none. */
	Charge charge;
	/** The half ticks a route ranks behind for using it, where consumables are saved. 0 for what uses up nothing but a fare. */
	int fee;

	@Value
	public static class Charge
	{
		/** The uses each such item holds, where its name carries them: "Amulet of glory(4)". Null where no name does. */
		Map<Integer, Integer> usesByItem;
		/** The name its count is remembered by. Null where nothing counts it. */
		String countedAs;
		/** The var that counts the uses taken, with the number it stays below: "varbit 4816 < 5" leaves five less the var. Null where no var counts them. */
		Condition.Var countedBy;
	}

	public enum Spellbook
	{
		STANDARD, ANCIENT, LUNAR, ARCEUUS
	}
}
