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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.runelite.api.coords.WorldPoint;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Assume;
import org.junit.Test;

/**
 * Writes down the baked steps the maxed made-up account cannot walk to from Lumbridge, by one flood a step. A list to
 * read, not a check: it takes minutes and runs only when asked for, with -DlistStepsNoWalkReaches=true.
 */
public class StepsNoWalkReachesTest
{
	private static final Path LIST = Path.of("build", "steps-no-walk-reaches.tsv");
	private static final WorldPoint LUMBRIDGE = new WorldPoint(3222, 3218, 0);
	private static final String MAXED = "maxed";

	@Test
	public void listTheStepsNoWalkReaches() throws IOException
	{
		Assume.assumeTrue(Boolean.getBoolean("listStepsNoWalkReaches"));
		BakedFile baked = new BakedFile(RuneLiteAPI.GSON);
		CollisionMap map;
		try (InputStream file = BakedFile.class.getResourceAsStream("collision-map.bin"))
		{
			map = CollisionMap.read(file);
		}
		PlayerState player = MadeUpAccount.all().stream()
			.filter(account -> account.getName().equals(MAXED)).findFirst().orElseThrow().playerState();
		Evaluator evaluator = new Evaluator();
		List<Transport> rides = baked.load("transports", Transport.class).stream()
			.filter(transport -> transport.getStart() != null)
			.collect(Collectors.toList());
		List<Transport> crossings = baked.load("crossings", Transport.class);
		OpenRows rows = OpenRows.of(rides, crossings,
			row -> row.getNeeds() == null || evaluator.holds(row.getNeeds(), player), row -> row.getWalkInsideTheHouse());
		List<Transport> closed = Stream.concat(rides.stream(), crossings.stream())
			.filter(row -> row.getNeeds() != null && !evaluator.holds(row.getNeeds(), player))
			.collect(Collectors.toList());

		List<String> notReached = new ArrayList<>();
		for (Step step : baked.load("steps", Step.class))
		{
			if (step.getArea() == null && step.getTile() == null)
			{
				continue;
			}
			WorldPoint tile = step.getTile();
			Area area = step.getArea() != null ? step.getArea()
				: new Area(List.of(new Area.Rectangle(tile.getX(), tile.getY(), tile.getX(), tile.getY(), tile.getPlane())));
			WalkCosts costs = new Flood(map, rows).to(area);
			if (costs.from(LUMBRIDGE.getX(), LUMBRIDGE.getY(), LUMBRIDGE.getPlane()) == WalkCosts.NOT_REACHED)
			{
				Area.Rectangle first = area.getRectangles().get(0);
				notReached.add(step.getKey() + "\t" + step.getTier() + "\t" + first.getWest() + "," + first.getSouth() + ","
					+ first.getPlane() + "\t" + costs.getTilesReached() + "\t" + closedRowsLandingWhere(costs, closed));
			}
		}
		Files.createDirectories(LIST.getParent());
		Files.write(LIST, notReached);
	}

	/** The closed rows that would lead in: each lands on a tile the flood reached. */
	private static String closedRowsLandingWhere(WalkCosts reached, List<Transport> closed)
	{
		return closed.stream()
			.filter(row -> row.getLanding().getRectangles().stream().flatMap(Area.Rectangle::tiles)
				.anyMatch(tile -> reached.from(tile.getX(), tile.getY(), tile.getPlane()) != WalkCosts.NOT_REACHED))
			.map(row -> row.getName() + (row.getDestination() == null ? "" : " to " + row.getDestination())
				+ " [" + RuneLiteAPI.GSON.toJson(row.getNeeds()) + "]")
			.distinct()
			.limit(4)
			.collect(Collectors.joining(" | "));
	}
}
