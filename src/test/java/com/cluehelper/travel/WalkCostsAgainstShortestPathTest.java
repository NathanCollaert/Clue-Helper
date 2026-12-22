package com.cluehelper.travel;

import com.cluehelper.MadeUpAccount;
import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Area;
import com.cluehelper.model.Step;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.runelite.api.coords.WorldPoint;
import net.runelite.http.api.RuneLiteAPI;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

/**
 * Sets the flood's costs beside those of Shortest Path's own search, for every made-up account and a spread of pairs.
 * Like for like: the rows carry Shortest Path's own times, a door costs nothing, and a tick counts as much as a tile,
 * which is how Shortest Path counts.
 */
public class WalkCostsAgainstShortestPathTest
{
	/** Every difference that has been read and explained, in the tools repository. */
	private static final Path READ_DIFFERENCES = Path.of("..", "Clue-Helper-Tools", "hand", "walk-differences.tsv");
	private static final Path FOUND_DIFFERENCES = Path.of("build", "walk-differences.tsv");
	/** What the tools' task asks Shortest Path about. Written by this test, so the two always speak of the same pairs. */
	/** For reading a difference: each one again, with the rows the flood's course takes and those Shortest Path took. */
	private static final Path ROWS_OF_THE_DIFFERENCES = Path.of("build", "walk-differences-rows.tsv");
	private static final Path PAIRS = Path.of("build", "walk-pairs.tsv");
	private static final String COSTS_OF_SHORTEST_PATH = "/com/cluehelper/data/shortest-path-walk-costs.tsv";
	private static final List<WorldPoint> STARTS = List.of(
		new WorldPoint(3222, 3218, 0), new WorldPoint(2662, 3305, 0), new WorldPoint(1697, 3140, 0));
	private static final int TARGETS = 40;
	private static final String NO_WAY = "none";
	private static final String NOT_ASKED = "not asked";

	private final BakedFile baked = new BakedFile(RuneLiteAPI.GSON);
	private final Evaluator evaluator = new Evaluator();

	@Test
	public void differsFromShortestPathOnlyWhereThatHasBeenRead() throws IOException
	{
		CollisionMap map = map();
		List<WorldPoint> targets = targets(map);
		Files.createDirectories(PAIRS.getParent());
		Files.write(PAIRS, STARTS.stream()
			.flatMap(start -> targets.stream().map(target -> written(start) + "\t" + written(target)))
			.collect(Collectors.toList()));
		Map<String, String> costOfShortestPath = cellOfShortestPath(3);
		Map<String, String> rowsOfShortestPath = cellOfShortestPath(4);
		List<Transport> rides = baked.load("transports", Transport.class).stream()
			.filter(transport -> transport.getStart() != null)
			.map(ride -> withTicks(ride, ride.getTicks()))
			.collect(Collectors.toList());
		List<Transport> crossings = crossingsOnShortestPathsOwnTimes();

		Map<String, OpenRows> rowsByAccount = new LinkedHashMap<>();
		for (MadeUpAccount account : MadeUpAccount.all())
		{
			PlayerState player = account.playerState();
			rowsByAccount.put(account.getName(), OpenRows
				.of(rides, crossings, row -> row.getNeeds() == null || evaluator.holds(row.getNeeds(), player),
					row -> row.getWalkInsideTheHouse())
				.withHalfTicksATick(1));
		}
		Set<String> found = new TreeSet<>();
		Set<String> rowsTaken = new TreeSet<>();
		Map<OpenRows, OpenRows.RowsByTile> rowsByStart = new HashMap<>();
		for (WorldPoint target : targets)
		{
			// One flood for the accounts whose rows have the same answers, and none kept beyond its target.
			Map<OpenRows, WalkCosts> floods = new HashMap<>();
			rowsByAccount.forEach((account, rows) ->
			{
				WalkCosts costs = floods.computeIfAbsent(rows, made -> floodCountingAsShortestPath(map, made, target));
				for (WorldPoint start : STARTS)
				{
					int halfTicks = costs.from(start.getX(), start.getY(), start.getPlane());
					String ofV2 = halfTicks == WalkCosts.NOT_REACHED ? NO_WAY : String.valueOf(halfTicks);
					String pair = account + "\t" + written(start) + "\t" + written(target);
					String ofShortestPath = costOfShortestPath.getOrDefault(pair, NOT_ASKED);
					if (!ofV2.equals(ofShortestPath))
					{
						found.add(pair + "\t" + ofV2 + "\t" + ofShortestPath);
						rowsTaken.add(pair + "\t" + ofV2 + "\t" + ofShortestPath + "\t" + rowsFrom(start, costs, rowsByStart.computeIfAbsent(rows, OpenRows::byStart), map)
							+ "\t" + rowsOfShortestPath.getOrDefault(pair, ""));
					}
				}
			});
		}
		Files.write(FOUND_DIFFERENCES, found);
		Files.write(ROWS_OF_THE_DIFFERENCES, rowsTaken);

		Set<String> notRead = new TreeSet<>(found);
		notRead.removeAll(readDifferences());
		assertEquals("Differences with Shortest Path that are not in " + READ_DIFFERENCES + "; every one found is in "
			+ FOUND_DIFFERENCES.toAbsolutePath() + ". \"" + NOT_ASKED + "\" asks for the tools' task walkCostsOfShortestPath.",
			"", String.join("\n", notRead));
	}

	private static WalkCosts floodCountingAsShortestPath(CollisionMap map, OpenRows rows, WorldPoint target)
	{
		Flood flood = new Flood(map, rows);
		flood.halfTicksOfADoor = 0;
		return flood.to(new Area(List.of(new Area.Rectangle(target.getX(), target.getY(), target.getX(), target.getY(), target.getPlane()))));
	}

	/** A spread of the places of the baked steps with a tile: the first tile of each that a player can stand on. */
	private List<WorldPoint> targets(CollisionMap map)
	{
		List<WorldPoint> everyPlace = baked.load("steps", Step.class).stream()
			.filter(step -> step.getTile() != null)
			.map(step -> step.getArea() != null ? step.getArea().getRectangles().get(0).tiles().findFirst().orElseThrow() : step.getTile())
			.filter(tile -> map.canStandOn(tile.getX(), tile.getY(), tile.getPlane()))
			.distinct()
			.collect(Collectors.toList());
		return IntStream.range(0, TARGETS)
			.mapToObj(place -> everyPlace.get(place * everyPlace.size() / TARGETS))
			.collect(Collectors.toList());
	}

	/** The baked crossings, each with the time Shortest Path's own table gives it: nought where it gives none. */
	private List<Transport> crossingsOnShortestPathsOwnTimes()
	{
		List<Transport> crossings = baked.load("crossings", Transport.class);
		List<Integer> ticks;
		try (InputStream file = getClass().getResourceAsStream("/com/cluehelper/data/crossing-ticks-of-shortest-path.json"))
		{
			ticks = baked.read(new InputStreamReader(file, StandardCharsets.UTF_8), Integer.class);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
		assertEquals("The bake writes a time for every crossing", crossings.size(), ticks.size());
		return IntStream.range(0, crossings.size())
			.mapToObj(place -> withTicks(crossings.get(place), ticks.get(place)))
			.collect(Collectors.toList());
	}

	/** The row at one time, with nothing before the click: Shortest Path has one time for a row. */
	private static Transport withTicks(Transport row, int ticks)
	{
		return new Transport(row.getName(), row.getDestination(), row.getStart(), row.getLanding(), row.getNetwork(),
			row.getNeeds(), row.getSpellbook(), 0, 0, ticks, row.getUsesUp(), row.getCharge(), row.getFee());
	}

	/**
	 * By account, start and target: a cell of the file the tools' task wrote. The fourth is the cost, or that there is
	 * no way; the fifth the rows taken, or why the search stopped. Empty until the task has been run.
	 */
	private Map<String, String> cellOfShortestPath(int cell) throws IOException
	{
		Map<String, String> cellByPair = new HashMap<>();
		try (InputStream file = getClass().getResourceAsStream(COSTS_OF_SHORTEST_PATH))
		{
			if (file != null)
			{
				for (String row : new String(file.readAllBytes(), StandardCharsets.UTF_8).split("\n"))
				{
					String[] cells = row.split("\t", -1);
					if (cells.length > cell)
					{
						cellByPair.put(cells[0] + "\t" + cells[1] + "\t" + cells[2], cells[cell].trim());
					}
				}
			}
		}
		return cellByPair;
	}

	/**
	 * The rows of one cheapest way from a tile, read back from the costs. Not `WalkCosts.courseFrom`: that trusts every
	 * row to cost something, which holds for the baked times and not for Shortest Path's, where a row may cost nought.
	 */
	private static String rowsFrom(WorldPoint start, WalkCosts costs, OpenRows.RowsByTile rowsByStart, CollisionMap map)
	{
		List<String> taken = new ArrayList<>();
		Set<WorldPoint> stoodOn = new HashSet<>();
		WorldPoint tile = start;
		while (costs.from(tile.getX(), tile.getY(), tile.getPlane()) > 0 && stoodOn.add(tile))
		{
			WorldPoint from = tile;
			int cost = costs.from(from.getX(), from.getY(), from.getPlane());
			int steps = map.stepsFrom(from.getX(), from.getY(), from.getPlane());
			Optional<WorldPoint> aStepOn = IntStream.range(0, Flood.STEP_X.length)
				.filter(step -> (steps & 1 << step) != 0)
				.mapToObj(step -> from.dx(Flood.STEP_X[step]).dy(Flood.STEP_Y[step]))
				.filter(beside -> costs.from(beside.getX(), beside.getY(), beside.getPlane()) == cost - 1)
				.findFirst();
			if (aStepOn.isPresent())
			{
				tile = aStepOn.get();
				continue;
			}
			tile = null;
			for (OpenRows.Link row : rowsByStart.linksAt(Flood.packed(from.getX(), from.getY(), from.getPlane())))
			{
				Optional<WorldPoint> landing = IntStream.of(row.getLandingTiles()).mapToObj(Flood::unpacked)
					.filter(landedOn -> !stoodOn.contains(landedOn)
						&& costs.from(landedOn.getX(), landedOn.getY(), landedOn.getPlane()) == cost - row.getHalfTicks())
					.findFirst();
				if (landing.isPresent())
				{
					taken.add(row.getRow().getName() + " " + written(from) + " (" + row.getHalfTicks() + "t)");
					tile = landing.get();
					break;
				}
			}
			if (tile == null)
			{
				taken.add("lost at " + written(from));
				break;
			}
		}
		return String.join(" | ", taken);
	}

	private static CollisionMap map() throws IOException
	{
		try (InputStream file = BakedFile.class.getResourceAsStream("collision-map.bin"))
		{
			return CollisionMap.read(file);
		}
	}

	private static String written(WorldPoint tile)
	{
		return tile.getX() + "," + tile.getY() + "," + tile.getPlane();
	}

	/** The first five cells of each row: the account, the start, the target and the two costs. The sixth says why. */
	private static Set<String> readDifferences() throws IOException
	{
		if (!Files.exists(READ_DIFFERENCES))
		{
			return Set.of();
		}
		return Files.readAllLines(READ_DIFFERENCES).stream()
			.filter(row -> !row.startsWith("#") && row.contains("\t"))
			.map(row -> String.join("\t", List.of(row.split("\t")).subList(0, 5)))
			.collect(Collectors.toSet());
	}
}
