package com.cluehelper.route;

import com.cluehelper.model.*;
import com.cluehelper.travel.Course.*;
import java.util.*;
import java.util.stream.*;
import lombok.Value;

/** The walks and moves from where the player stands to a step's area, in order. */
@Value
public class Route
{
	List<Stretch> stretches;

	public int halfTicks()
	{
		return stretches.stream().mapToInt(Stretch::getHalfTicks).sum();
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
}
