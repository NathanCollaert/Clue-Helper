package com.cluehelper.travel;

import com.cluehelper.model.*;
import java.util.*;
import java.util.function.*;
import java.util.stream.*;
import lombok.*;

/**
 * The yes or no of every ride and crossing for a player at one moment: what a flood follows besides the map. Two of
 * these are equal when every row has the same answer.
 */
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class OpenRows
{
	private static final Link[] NO_LINKS = {};
	private static final int HALF_TICKS_A_TICK = 2;

	/** The rides first, then the crossings. */
	final List<Transport> rows;

	/** The place among the rows of the first crossing. */
	final int crossingsFrom;

	/** The yes of each row, by its place among the rows. */
	@EqualsAndHashCode.Include
	final BitSet open;

	/** What a tick of a row costs. A test counts as Shortest Path does: a tick as much as a tile. */
	@With(AccessLevel.PACKAGE)
	final int halfTicksATick;

	/** Asks about every row once, in the order given. */
	public static OpenRows of(List<Transport> rides, List<Transport> crossings, Predicate<Transport> isOpen)
	{
		List<Transport> rows = Stream.concat(rides.stream(), crossings.stream()).collect(Collectors.toList());
		BitSet open = new BitSet();
		for (int place = 0; place < rows.size(); place++)
		{
			open.set(place, isOpen.test(rows.get(place)));
		}
		return new OpenRows(rows, rides.size(), open, HALF_TICKS_A_TICK);
	}

	/** These answers with one row closed. The same answers for a row that is not among them. */
	public OpenRows without(Transport row)
	{
		BitSet stillOpen = (BitSet) open.clone();
		int place = rows.indexOf(row);
		if (place >= 0)
		{
			stillOpen.clear(place);
		}
		return new OpenRows(rows, crossingsFrom, stillOpen, halfTicksATick);
	}

	/** The rows open here that the other answers close. Both are answers about the same rows. */
	public List<Transport> openButNotIn(OpenRows other)
	{
		BitSet onlyHere = (BitSet) open.clone();
		onlyHere.andNot(other.open);
		return onlyHere.stream().mapToObj(rows::get).collect(Collectors.toList());
	}

	/** The open rows by the tile each lands on, each with the tiles it starts on. Takes a while: the flood's to make. */
	RowsByTile byLanding()
	{
		return byTile(Link::getLandingTiles, Link::getStartTiles);
	}

	/** The open rows by the tile each starts on, each with the tiles it lands on. */
	RowsByTile byStart()
	{
		return byTile(Link::getStartTiles, Link::getLandingTiles);
	}

	private RowsByTile byTile(Function<Link, int[]> tilesToFindItBy, Function<Link, int[]> tilesAtItsOtherEnd)
	{
		SortedMap<Integer, List<Link>> linksByTile = new TreeMap<>();
		for (Link link : links())
		{
			Link fromThisEnd = link.withOtherEndTiles(tilesAtItsOtherEnd.apply(link));
			for (int tile : tilesToFindItBy.apply(link))
			{
				linksByTile.computeIfAbsent(tile, found -> new ArrayList<>()).add(fromThisEnd);
			}
		}
		return new RowsByTile(
			linksByTile.keySet().stream().mapToInt(Integer::intValue).toArray(),
			linksByTile.values().stream().map(links -> links.toArray(NO_LINKS)).toArray(Link[][]::new));
	}

	/** Every start and landing an open row joins: its own, and for a stop of a network every other open stop's start. */
	private List<Link> links()
	{
		List<Link> links = new ArrayList<>();
		Map<String, List<Transport>> stopsByNetwork = new HashMap<>();
		for (int place = open.nextSetBit(0); place >= 0; place = open.nextSetBit(place + 1))
		{
			Transport row = rows.get(place);
			if (row.getNetwork() == null)
			{
				links.add(link(row, row, place >= crossingsFrom));
			}
			else
			{
				stopsByNetwork.computeIfAbsent(row.getNetwork(), network -> new ArrayList<>()).add(row);
			}
		}
		for (List<Transport> stops : stopsByNetwork.values())
		{
			for (Transport landedOn : stops)
			{
				// A stop is reached from where every other stop of its network is boarded, and never from itself.
				stops.stream()
					.filter(boarded -> boarded != landedOn)
					.forEach(boarded -> links.add(link(landedOn, boarded, false)));
			}
		}
		return links;
	}

	private Link link(Transport row, Transport boarded, boolean isCrossing)
	{
		int halfTicks = halfTicksATick * (row.getTicksBefore() + row.getTicks());
		return new Link(row, tilesOf(boarded.getStart()), tilesOf(row.getLanding()), null, halfTicks, isCrossing);
	}

	private static int[] tilesOf(Area area)
	{
		return area.getRectangles().stream()
			.flatMap(Area.Rectangle::tiles)
			.mapToInt(tile -> Flood.packed(tile.getX(), tile.getY(), tile.getPlane()))
			.toArray();
	}

	@Value
	static class RowsByTile
	{
		/** In rising order, so a tile is found by halving. */
		int[] tiles;
		Link[][] linksOfTile;

		Link[] linksAt(int packedTile)
		{
			int found = Arrays.binarySearch(tiles, packedTile);
			return found < 0 ? NO_LINKS : linksOfTile[found];
		}
	}

	/** One open row from where it is taken to where it lands. The row of a network's stop is the stop landed on. */
	@Value
	static class Link
	{
		Transport row;
		int[] startTiles;
		int[] landingTiles;
		/** The tiles at the end it was not found by. */
		@With
		int[] otherEndTiles;
		int halfTicks;
		/** A crossing is part of a walk; a ride is a stretch of its own. */
		boolean crossing;
	}
}
