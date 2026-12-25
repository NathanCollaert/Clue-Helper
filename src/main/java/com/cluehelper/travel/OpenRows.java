package com.cluehelper.travel;

import com.cluehelper.model.*;
import java.util.*;
import java.util.function.*;
import java.util.stream.*;
import lombok.*;
import lombok.experimental.PackagePrivate;
import net.runelite.api.coords.WorldPoint;

/**
 * The yes or no of every ride and crossing for a player at one moment, with the walk inside the player's house before
 * each: what a flood follows besides the map. Two of these are equal when every row has the same answer and walk.
 */
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class OpenRows
{
	private static final Link[] NO_LINKS = {};
	/** Multiplied by this, tiles that lie together get places far apart. */
	private static final int SPREADS_TILES = 0x9E3779B1;
	private static final int BITS_OF_A_PLACE = 20;
	private static final int HALF_TICKS_A_TICK = 2;
	/** With every row open: what one the player cannot use adds, so that it is taken only where no way of 500 ticks more goes round it. */
	private static final int HALF_TICKS_FOR_A_CLOSED_ROW = 1000;
	private static final Predicate<WorldPoint> NOWHERE = tile -> false;

	/** The rides first, then the crossings. */
	final List<Transport> rows;

	/** The place among the rows of the first crossing. */
	final int crossingsFrom;

	/** The yes of each row, by its place among the rows. */
	@EqualsAndHashCode.Include
	@With(AccessLevel.PRIVATE)
	final BitSet open;

	/** The ticks walked inside the house before each row, by its place among the rows. */
	@EqualsAndHashCode.Include
	final int[] walks;

	/** What a tick of a row costs. A test counts as Shortest Path does: a tick as much as a tile. */
	@With(AccessLevel.PACKAGE)
	final int halfTicksATick;

	/** The tiles a flood may not enter. Two of these are equal only with the very same test. */
	@EqualsAndHashCode.Include
	@With
	@PackagePrivate
	final Predicate<WorldPoint> closedTiles;

	/** The rows open only by {@link #withEveryRowOpen}. */
	@EqualsAndHashCode.Include
	@With(AccessLevel.PRIVATE)
	final BitSet opened;

	/** Asks about every row once, in the order given, and for each open row its walk inside the house. */
	public static OpenRows of(List<Transport> rides, List<Transport> crossings, Predicate<Transport> isOpen,
		ToIntFunction<Transport> walkOf)
	{
		List<Transport> rows = Stream.concat(rides.stream(), crossings.stream()).collect(Collectors.toList());
		BitSet open = new BitSet();
		int[] walks = new int[rows.size()];
		for (int place = 0; place < rows.size(); place++)
		{
			open.set(place, isOpen.test(rows.get(place)));
			walks[place] = open.get(place) ? walkOf.applyAsInt(rows.get(place)) : 0;
		}
		return new OpenRows(rows, rides.size(), open, walks, HALF_TICKS_A_TICK, NOWHERE, new BitSet());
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
		return withOpen(stillOpen);
	}

	/** These answers for a player who lacks nothing, each row closed here at a cost of its own. A row to leave out stays as it is. */
	public OpenRows withEveryRowOpen(Predicate<Transport> isLeftOut)
	{
		BitSet everyRow = (BitSet) open.clone();
		IntStream.range(0, rows.size()).filter(place -> !isLeftOut.test(rows.get(place))).forEach(everyRow::set);
		BitSet closed = (BitSet) everyRow.clone();
		closed.andNot(open);
		return withOpen(everyRow).withOpened(closed);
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
		BitSet placesTaken = new BitSet();
		linksByTile.keySet().forEach(tile -> placesTaken.set(RowsByTile.placeOf(tile)));
		return new RowsByTile(
			placesTaken,
			linksByTile.keySet().stream().mapToInt(Integer::intValue).toArray(),
			linksByTile.values().stream().map(links -> links.toArray(NO_LINKS)).toArray(Link[][]::new));
	}

	/** Every start and landing an open row joins: its own, and for a stop of a network every other open stop's start. */
	private List<Link> links()
	{
		List<Link> links = new ArrayList<>();
		Map<String, List<Integer>> stopsByNetwork = new HashMap<>();
		for (int place = open.nextSetBit(0); place >= 0; place = open.nextSetBit(place + 1))
		{
			String network = rows.get(place).getNetwork();
			if (network == null)
			{
				links.add(link(place, place, place >= crossingsFrom));
			}
			else
			{
				stopsByNetwork.computeIfAbsent(network, stops -> new ArrayList<>()).add(place);
			}
		}
		for (List<Integer> stops : stopsByNetwork.values())
		{
			for (int landedOn : stops)
			{
				// A stop is reached from where every other stop of its network is boarded, and never from itself.
				stops.stream()
					.filter(boarded -> boarded != landedOn)
					.forEach(boarded -> links.add(link(landedOn, boarded, false)));
			}
		}
		return links;
	}

	/** A row's own time, after the walk to where it is boarded: for a stop of a network, the stop boarded at. */
	private Link link(int landedOn, int boardedAt, boolean isCrossing)
	{
		Transport row = rows.get(landedOn);
		int forAClosedRow = opened.get(landedOn) || opened.get(boardedAt) ? HALF_TICKS_FOR_A_CLOSED_ROW : 0;
		int halfTicks = halfTicksATick * (walks[boardedAt] + row.getTicksBefore() + row.getTicks()) + forAClosedRow;
		return new Link(row, tilesOf(rows.get(boardedAt).getStart()), tilesOf(row.getLanding()), null, halfTicks, isCrossing);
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
		/** The place of each tile with rows. Most tiles a flood asks for have none, and this mostly says so without a search. */
		BitSet placesTaken;
		/** In rising order, so a tile is found by halving. */
		int[] tiles;
		Link[][] linksOfTile;

		Link[] linksAt(int packedTile)
		{
			int found = placesTaken.get(placeOf(packedTile)) ? Arrays.binarySearch(tiles, packedTile) : -1;
			return found < 0 ? NO_LINKS : linksOfTile[found];
		}

		/** Two tiles can share a place. */
		private static int placeOf(int packedTile)
		{
			return packedTile * SPREADS_TILES >>> Integer.SIZE - BITS_OF_A_PLACE;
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
