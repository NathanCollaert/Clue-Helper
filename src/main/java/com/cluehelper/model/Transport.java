package com.cluehelper.model;

import java.util.*;
import java.util.stream.Stream;
import lombok.Value;

/** A teleport or a ride: one way of moving that is not walking. */
@Value
public class Transport
{
	/** What is clicked, as the game words it: "Games necklace". */
	String name;
	/** The place as the game's list names it: "Burthorpe". Null for a transport with one place. */
	String destination;
	/** What is pressed in that list to pick the place: "1", or a fairy ring's code. Null where no key is known. */
	String key;
	/** Where it is used from; for a stop of a network, where that stop is boarded. Null for anywhere. */
	Area start;
	Area landing;
	/** Null for most. A stop of a network is reached from the start of every other stop of that network. */
	String network;
	/** Null for a transport that asks nothing. */
	Condition needs;
	/** The book a spell is cast from. Null for what is no spell: a route may change book for a spell. */
	Spellbook spellbook;
	/**
	 * From the entry portal of the player's house to the piece a row starts at, before its first click: a marked
	 * default, which the walk measured in the player's own house replaces. 0 for a row that does not start in the house,
	 * and for the exit portal, where every walk begins.
	 */
	int walkInsideTheHouse;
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
	/** What the guide shows in place of its name, place and key, one for each act. Null where those are its one line. */
	List<SubStep> program;
	/** What is clicked for it. Null where that is not known, or is no one thing. */
	Target target;

	/**
	 * What the guide shows for it, one after another: its program, or the one line of its name and its place.
	 *
	 * @param keyOfThePlace what is pressed for the place, null for none
	 */
	public List<SubStep> acts(String keyOfThePlace)
	{
		String line = name + (destination == null ? "" : ": [" + destination + "]") + (keyOfThePlace == null ? "" : " - {" + keyOfThePlace + "}");
		return program != null ? program : List.of(new SubStep(line, target, null, null));
	}

	/** The items an act of it waits to be gone, as the place it leads to lets nobody bring them. */
	public Stream<Integer> notLetIn()
	{
		return Stream.ofNullable(program).flatMap(List::stream).flatMap(SubStep::itemsToBeRidOf);
	}

	/** Whether another row leads from the same place to the same landing: another blade for one web, another fare for one boat. */
	public boolean isTheSameWayAs(Transport other)
	{
		return Objects.equals(start, other.start) && landing.equals(other.landing);
	}

	@Value
	public static class Charge
	{
		/** The uses each such item holds, where its name carries them: "Amulet of glory(4)". Null where no name does. */
		Map<Integer, Integer> usesByItem;
		/** The name its count is remembered by. Null where nothing counts it. */
		String countedAs;
		/** The var that counts the uses taken, with the number it stays below: "varbit 4816 < 5" leaves five less the var. Null where no var counts them. */
		Condition.Var countedBy;
		/**
		 * What the last use left adds to the rank of a route, in half ticks, whatever "Save consumables" says: a use adds
		 * this over the uses left. Null for none.
		 */
		Integer halfTicksForTheLast;
	}

	public enum Spellbook
	{
		STANDARD, ANCIENT, LUNAR, ARCEUUS
	}
}
