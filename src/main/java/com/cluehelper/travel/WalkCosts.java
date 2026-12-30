package com.cluehelper.travel;

import com.cluehelper.model.*;
import java.util.*;
import java.util.function.ObjIntConsumer;
import java.util.stream.*;
import lombok.*;
import lombok.experimental.PackagePrivate;
import net.runelite.api.coords.WorldPoint;

/**
 * What a flood gives: the cost of the way to its area from every tile it reached, in half ticks, so that a run of
 * one tile costs 1, and the course there read back from those costs. The flood is spread only as far as it is asked
 * to ({@link #settleTo}), and a tile it has not settled yet reads as not reached. For one thread at a time.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class WalkCosts
{
	public static final int NOT_REACHED = -1;
	/** To settle this is to spread the flood over all it reaches. */
	public static final int EVERY_COST = Integer.MAX_VALUE;

	// West, east, south, north, then south-west, south-east, north-west, north-east, as places among Flood's steps.
	private static final int[] STEPS_IN_THE_GAMES_ORDER = {6, 2, 4, 0, 5, 3, 7, 1};
	/**
	 * Of two rows as quick from a tile the one with the smaller fee is taken, then the one that spends less, since a
	 * fare of coins has no fee, then the first by name.
	 */
	private static final Comparator<Transport> LEAST_USED_UP = Comparator.comparingInt(Transport::getFee)
		.thenComparingInt(row -> row.getUsesUp() == null ? 0 : row.getUsesUp().stream().mapToInt(Condition.Has::getCount).sum())
		.thenComparing(Transport::getName);
	private static final int REGIONS_ACROSS = 256;
	private static final int TILES_ACROSS = REGIONS_ACROSS * 64;
	private static final int PLANES = 4;
	private static final int TILES_OF_A_REGIONS_PLANE = 64 * 64;
	// A cost is kept one higher than it is, so that a tile the flood never touched reads as nought.
	private static final int HIGHEST_COST = 0xFFFF - 1;

	/** Two bytes a tile, in a block for each region and plane the flood touched; null where it touched none. */
	final short[][] costsOfRegionAndPlane = new short[REGIONS_ACROSS * REGIONS_ACROSS * PLANES][];

	/** What the flood followed, to read a course back by. */
	final CollisionMap map;
	final OpenRows.RowsByTile rowsByStart;
	final int halfTicksOfADoor;
	/** The tiles the flood began on at a cost above nought, each with that cost. */
	final Map<WorldPoint, Integer> beganAbove;
	/** Spreads the flood on up to a cost. Null for a search outward, which is not spread on. */
	final ObjIntConsumer<WalkCosts> spreadOn;

	/** No tile that costs this or less can still get cheaper. */
	@PackagePrivate
	int settledTo = -1;

	@Getter
	int tilesReached;

	/** Spreads the flood on until it has every tile that costs this or less. Goes on from where it was left. */
	public void settleTo(int halfTicks)
	{
		if (settledTo < halfTicks)
		{
			spreadOn.accept(this, halfTicks);
		}
	}

	/** Whether the flood has every tile it can reach. */
	public boolean isSettled()
	{
		return settledTo == EVERY_COST;
	}

	/**
	 * The cheapest way to the area from a tile. From a tile the map says cannot be stood on, where a player can stand
	 * all the same, it starts at the cheapest tile beside it. Empty where the flood has not reached. The same tile always
	 * gives the same course.
	 */
	public Optional<Course> courseFrom(WorldPoint tile)
	{
		return tileToStartFrom(tile).map(this::courseFromAReachedTile);
	}

	/** What the way costs from where {@link #courseFrom} starts for a tile. {@link #NOT_REACHED} where there is no course. */
	public int halfTicksFrom(WorldPoint tile)
	{
		return tileToStartFrom(tile).map(this::from).orElse(NOT_REACHED);
	}

	/**
	 * For costs counted outward from a start, with the rows found by their landings: the way from that start to a tile
	 * the search reached. It is read back from the tile and turned round.
	 */
	Course courseOutTo(WorldPoint reached)
	{
		List<Course.Stretch> outward = new ArrayList<>();
		for (Course.Stretch back : courseFromAReachedTile(reached).getStretches())
		{
			List<WorldPoint> tiles = new ArrayList<>(back.getTiles());
			// Read back, a crossing was met on the tile it lands on: it is taken on the tile after that one.
			List<Course.Crossing> crossings = back.getCrossings().stream()
				.map(met -> new Course.Crossing(met.getRow(), tiles.get(tiles.indexOf(met.getTakenAt()) + 1)))
				.collect(Collectors.toCollection(ArrayList::new));
			Collections.reverse(tiles);
			Collections.reverse(crossings);
			outward.add(0, new Course.Stretch(tiles, back.getHalfTicks(), back.getMove(), crossings));
		}
		return new Course(outward);
	}

	private Optional<WorldPoint> tileToStartFrom(WorldPoint tile)
	{
		if (from(tile) != NOT_REACHED)
		{
			return Optional.of(tile);
		}
		boolean aRowMayStillReachIt = !isSettled()
			&& rowsByStart.linksAt(Flood.packed(tile.getX(), tile.getY(), tile.getPlane())).length > 0;
		// A tile the map lets a player stand on and the flood did not reach is shut in: its neighbours are behind a wall.
		if (aRowMayStillReachIt || map.canStandOn(tile.getX(), tile.getY(), tile.getPlane()))
		{
			return Optional.empty();
		}
		return IntStream.range(0, Flood.STEP_X.length)
			.mapToObj(step -> tile.dx(Flood.STEP_X[step]).dy(Flood.STEP_Y[step]))
			.filter(beside -> from(beside) != NOT_REACHED)
			.min(Comparator.comparingInt(this::from));
	}

	/** Takes the row that leads on from a tile, and walks to the next such tile or to the area where there is none. */
	private Course courseFromAReachedTile(WorldPoint start)
	{
		List<Course.Stretch> stretches = new ArrayList<>();
		List<WorldPoint> walked = new ArrayList<>(List.of(start));
		List<Course.Crossing> crossed = new ArrayList<>();
		for (WorldPoint tile = start; !isAnEnd(tile); tile = walked.get(walked.size() - 1))
		{
			Optional<Hop> byRow = rowOnFrom(tile);
			if (byRow.isEmpty())
			{
				walked.addAll(stepsToTheNextRowOrTheArea(tile));
			}
			else if (byRow.get().getRow().isCrossing())
			{
				crossed.add(new Course.Crossing(byRow.get().getRow().getRow(), tile));
				walked.add(byRow.get().getTo());
			}
			else
			{
				OpenRows.Link ride = byRow.get().getRow();
				addWalk(stretches, walked, crossed);
				stretches.add(new Course.Stretch(List.of(tile, byRow.get().getTo()), ride.getHalfTicks(), ride.getRow(), List.of()));
				walked = new ArrayList<>(List.of(byRow.get().getTo()));
				crossed = new ArrayList<>();
			}
		}
		addWalk(stretches, walked, crossed);
		return new Course(stretches);
	}

	/** A walk that never left its first tile is no stretch. */
	private void addWalk(List<Course.Stretch> stretches, List<WorldPoint> walked, List<Course.Crossing> crossed)
	{
		if (walked.size() > 1)
		{
			int halfTicks = from(walked.get(0)) - from(walked.get(walked.size() - 1));
			stretches.add(new Course.Stretch(walked, halfTicks, null, crossed));
		}
	}

	private Optional<Hop> rowOnFrom(WorldPoint tile)
	{
		return Arrays.stream(rowsByStart.linksAt(Flood.packed(tile.getX(), tile.getY(), tile.getPlane())))
			.flatMap(row -> Arrays.stream(row.getOtherEndTiles()).mapToObj(landing -> new Hop(row, Flood.unpacked(landing))))
			.filter(hop -> from(hop.getTo()) != NOT_REACHED && from(hop.getTo()) == from(tile) - hop.getRow().getHalfTicks())
			.min(Comparator.comparing(hop -> hop.getRow().getRow(), LEAST_USED_UP));
	}

	/**
	 * The tiles after this one that the game walks a player over to the nearest tile where a row leads on or the area
	 * begins. The game looks outward from the player a step at a time, trying the steps in a fixed order, and so does
	 * this, over the steps that each cost what the flood counted and no more.
	 */
	private List<WorldPoint> stepsToTheNextRowOrTheArea(WorldPoint start)
	{
		Map<WorldPoint, WorldPoint> cameFrom = new HashMap<>();
		Deque<WorldPoint> toLookFrom = new ArrayDeque<>(List.of(start));
		WorldPoint tile = start;
		while (tile == start || !isAnEnd(tile) && rowOnFrom(tile).isEmpty())
		{
			tile = toLookFrom.remove();
			for (int step : STEPS_IN_THE_GAMES_ORDER)
			{
				WorldPoint nearer = tile.dx(Flood.STEP_X[step]).dy(Flood.STEP_Y[step]);
				if (costsOneStepLess(nearer, tile, step) && cameFrom.putIfAbsent(nearer, tile) == null)
				{
					toLookFrom.add(nearer);
				}
			}
		}
		LinkedList<WorldPoint> steps = new LinkedList<>();
		for (WorldPoint walked = tile; walked != start; walked = cameFrom.get(walked))
		{
			steps.addFirst(walked);
		}
		return steps;
	}

	/** A tile the flood began on that nothing made cheaper: one that costs less was passed on the way to a better end. */
	private boolean isAnEnd(WorldPoint tile)
	{
		return from(tile) == beganAbove.getOrDefault(tile, 0);
	}

	/** The flood counted a step from the tile nearer the area, so that tile is asked for its step back to this one. */
	private boolean costsOneStepLess(WorldPoint nearer, WorldPoint tile, int step)
	{
		int stepBack = 1 << (step + Flood.STEP_X.length / 2) % Flood.STEP_X.length;
		int steps = map.stepsFrom(nearer.getX(), nearer.getY(), nearer.getPlane());
		boolean canBeStepped = (steps & stepBack) != 0;
		boolean isADoorway = (map.doorways(steps, nearer.getX(), nearer.getY(), nearer.getPlane()) & stepBack) != 0;
		int costOfTheStep = isADoorway ? 1 + halfTicksOfADoor : 1;
		return canBeStepped && from(nearer) != NOT_REACHED && from(nearer) == from(tile) - costOfTheStep;
	}

	private int from(WorldPoint tile)
	{
		int cost = reachedAt(tile.getX(), tile.getY(), tile.getPlane());
		return cost > settledTo ? NOT_REACHED : cost;
	}

	/** What the way from a tile costs however far off it is: spreads the flood over all it reaches first. */
	public int from(int x, int y, int plane)
	{
		settleTo(EVERY_COST);
		return reachedAt(x, y, plane);
	}

	/** What the flood has for a tile so far, which can still get cheaper while it is not settled. */
	int reachedAt(int x, int y, int plane)
	{
		if (x < 0 || y < 0 || x >= TILES_ACROSS || y >= TILES_ACROSS || plane < 0 || plane >= PLANES)
		{
			return NOT_REACHED;
		}
		short[] costs = costsOfRegionAndPlane[block(x, y, plane)];
		return costs == null ? NOT_REACHED : (costs[tileInBlock(x, y)] & 0xFFFF) - 1;
	}

	void set(int x, int y, int plane, int halfTicks)
	{
		if (halfTicks > HIGHEST_COST)
		{
			throw new IllegalStateException("A walk of " + halfTicks + " half ticks does not fit a cost");
		}
		int block = block(x, y, plane);
		if (costsOfRegionAndPlane[block] == null)
		{
			costsOfRegionAndPlane[block] = new short[TILES_OF_A_REGIONS_PLANE];
		}
		int tile = tileInBlock(x, y);
		// A tile can be reached again at a lower cost.
		if (costsOfRegionAndPlane[block][tile] == 0)
		{
			tilesReached++;
		}
		costsOfRegionAndPlane[block][tile] = (short) (halfTicks + 1);
	}

	/** The row that leads on from a tile, and the tile of its landings it is taken to. */
	@Value
	private static class Hop
	{
		OpenRows.Link row;
		WorldPoint to;
	}

	private static int block(int x, int y, int plane)
	{
		return ((x >> 6) * REGIONS_ACROSS + (y >> 6)) * PLANES + plane;
	}

	private static int tileInBlock(int x, int y)
	{
		return (y & 63) * 64 + (x & 63);
	}
}
