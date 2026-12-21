package com.cluehelper.route;

import com.cluehelper.model.*;
import com.cluehelper.travel.Course.*;
import java.util.*;
import java.util.stream.*;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/** The walks and moves from where the player stands to a step's area, in order, and the stop at a bank on the way. */
@Value
public class Route
{
	private static final int HALF_TICKS_TO_PUT_ON = 2;

	List<Stretch> stretches;

	/** For each crossing and move that asks it: the carried items to put on before it. */
	Map<Transport, List<Integer>> toPutOn;

	/** Null where the route stops at no bank. */
	BankStop stop;

	/** Putting on what one row asks is counted as a tick, which nobody timed in the game. */
	public int halfTicks()
	{
		return stretches.stream().mapToInt(Stretch::getHalfTicks).sum() + toPutOn.size() * HALF_TICKS_TO_PUT_ON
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

	/** The one stop of a route: the bank is opened, and what the rows after it ask is taken out. */
	@Value
	public static class BankStop
	{
		/** Opening a bank and taking out one kind of item are each counted as a tick, which nobody timed in the game. */
		private static final int HALF_TICKS_TO_OPEN = 2;
		private static final int HALF_TICKS_A_KIND_OF_ITEM = 2;

		/** How many of the route's stretches lead to the bank: none where the route begins on its tile. */
		int afterStretches;
		Bank bank;
		WorldPoint tile;
		/** For each row after the stop that only what the bank holds opens: the items to take out for it. */
		Map<Transport, List<Integer>> toTake;

		public int halfTicks()
		{
			return halfTicksToTake(toTake.values());
		}

		/** Closing the bank costs nothing: the next click does it. An item two rows ask is taken out once. */
		static int halfTicksToTake(Collection<List<Integer>> itemsOfEachRow)
		{
			long kinds = itemsOfEachRow.stream().flatMap(List::stream).distinct().count();
			return HALF_TICKS_TO_OPEN + (int) kinds * HALF_TICKS_A_KIND_OF_ITEM;
		}
	}
}
