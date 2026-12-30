package com.cluehelper.route;

import com.cluehelper.model.*;
import com.cluehelper.player.Remembered;
import com.cluehelper.travel.Course.*;
import java.util.*;
import java.util.stream.*;
import lombok.*;
import net.runelite.api.coords.WorldPoint;

/**
 * The walks and moves from where the player stands to a step's area, in order, by way of the place of each part still
 * to do before the last, and the stop at a bank on the way.
 */
@Value
public class Route
{
	private static final int HALF_TICKS_TO_PUT_ON = 2;

	@With
	List<Stretch> stretches;

	/** For each crossing and move that asks it: the carried items to put on before it. */
	Map<Transport, List<Integer>> toPutOn;

	/** Null where the route stops at no bank. */
	@With
	BankStop stop;

	/** For each part before the last: how many of the stretches lead to its place. Empty for a route to one place. */
	@With
	List<Integer> partsAfterStretches;

	/** This route with the place of a part reached where it ends. */
	Route reachingAPart()
	{
		return withPartsAfterStretches(Stream.concat(partsAfterStretches.stream(), Stream.of(stretches.size())).collect(Collectors.toList()));
	}

	/** This route and then another, which begins where this one ends, stops at no bank and leads to one place. */
	Route then(Route next)
	{
		Map<Transport, List<Integer>> toPutOnForBoth = new HashMap<>(next.toPutOn);
		toPutOnForBoth.putAll(toPutOn);
		return new Route(Stream.concat(stretches.stream(), next.stretches.stream()).collect(Collectors.toList()), toPutOnForBoth, stop, partsAfterStretches);
	}

	/** How many of the stretches lead to the first place on the route: past it another part begins. */
	public int stretchesToTheNextPlace()
	{
		return partsAfterStretches.isEmpty() ? stretches.size() : partsAfterStretches.get(0);
	}

	/** The stretches after the last teleport whose landing the player stands at: all up to there are taken. */
	public static List<Stretch> stillToTake(List<Stretch> stretches, WorldPoint tile)
	{
		int taken = stretches.size();
		while (taken > 0 && !stretches.get(taken - 1).isTeleportLandingBy(tile))
		{
			taken--;
		}
		return stretches.subList(taken, stretches.size());
	}

	/** This route with a move landed where it took the player, which can be far from the tile its row says. */
	Route landedAt(WorldPoint tile, Transport move)
	{
		return withStretches(stretches.stream()
			.map(stretch -> stretch.getMove() == move ? stretch.withTiles(List.of(stretch.getTiles().get(0), tile)) : stretch)
			.collect(Collectors.toList()));
	}

	/** Putting on what rows ask is counted as a tick, which nobody timed in the game. What is worn for one row stays on for the next. */
	public int halfTicks()
	{
		return stretches.stream().mapToInt(Stretch::getHalfTicks).sum() + new HashSet<>(toPutOn.values()).size() * HALF_TICKS_TO_PUT_ON
			+ (stop == null ? 0 : stop.halfTicks());
	}

	/** Rounded up: the player acts on a whole tick. */
	public int ticks()
	{
		return (halfTicks() + 1) / 2;
	}

	/** Every crossing and move, in the order they are taken. */
	public List<Transport> rows()
	{
		return stretches.stream().flatMap(Route::rowsOf).collect(Collectors.toList());
	}

	/** The crossings and moves that what the bank gave can pay. None on a route with no stop. */
	public List<Transport> rowsAfterTheStop()
	{
		return stop == null ? List.of()
			: stretches.stream().skip(stop.getAfterStretches()).flatMap(Route::rowsOf).collect(Collectors.toList());
	}

	/** What the crossings and moves spend, an entry for each time something is spent. */
	public List<Condition.Has> usesUp()
	{
		return rows().stream()
			.map(Transport::getUsesUp)
			.filter(Objects::nonNull)
			.flatMap(List::stream)
			.collect(Collectors.toList());
	}

	private static Stream<Transport> rowsOf(Stretch stretch)
	{
		Stream<Transport> crossed = stretch.getCrossings().stream().map(Crossing::getRow);
		return stretch.getMove() == null ? crossed : Stream.concat(crossed, Stream.of(stretch.getMove()));
	}

	/** The one stop of a route: the bank is opened, and what the rest of the route asks is taken out. */
	@Value
	public static class BankStop
	{
		/** Opening a bank and taking out one kind of item are each counted as a tick, which nobody timed in the game. */
		private static final int HALF_TICKS_TO_OPEN = 2;
		private static final int HALF_TICKS_A_KIND_OF_ITEM = 2;

		/** How many of the route's stretches lead to the bank: none where the route begins on its tile, as at the open bank. */
		int afterStretches;
		Bank bank;
		WorldPoint tile;
		/** What to take out, in the order the rest of the route asks it. */
		@With
		List<Withdrawal> withdrawals;
		/** What to put in the bank before the Wilderness, with how many of each. */
		@With
		Map<Integer, Integer> deposits;

		public int halfTicks()
		{
			return halfTicksToTake(bank, withdrawals.stream().map(Withdrawal::getItem).collect(Collectors.toSet()))
				+ deposits.size() * HALF_TICKS_A_KIND_OF_ITEM;
		}

		boolean hasNothingToMove()
		{
			return withdrawals.isEmpty() && deposits.isEmpty();
		}

		/** Closing the bank costs nothing: the next click does it. A bank the player has open is not opened again. */
		static int halfTicksToTake(Bank bank, Set<Integer> kinds)
		{
			return (bank.isOpen() ? 0 : HALF_TICKS_TO_OPEN) + kinds.size() * HALF_TICKS_A_KIND_OF_ITEM;
		}
	}

	/** One item to take out at a stop, how many, and from where. */
	@Value
	public static class Withdrawal
	{
		/** A rune pouch or a huntsman's kit where what is asked lies only in it. */
		int item;
		int amount;
		Remembered.Storage from;
	}
}
