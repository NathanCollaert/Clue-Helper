package com.cluehelper.travel;

import com.cluehelper.model.Area;
import com.cluehelper.model.Area.Rectangle;
import com.cluehelper.model.Transport;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import net.runelite.api.coords.WorldPoint;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class CourseTest
{
	@Test
	public void aFloodToSeveralEndsEndsACourseOnTheTileWhoseOwnCostItReachedAndPassesOneMadeCheaper()
	{
		// The third room: a doorway between its first tile and its second, and a step on to its last.
		WorldPoint dearEnd = new WorldPoint(105, 100, 0);
		WorldPoint cheapEnd = new WorldPoint(106, 100, 0);
		WalkCosts costs = settled(new Flood(FloodWithRowsTest.MAP, FloodTest.NO_ROWS).to(Map.of(dearEnd, 9, cheapEnd, 1)));

		Course course = costs.courseFrom(new WorldPoint(104, 100, 0)).orElseThrow();

		assertEquals("through the doorway, a step, and what the cheap end began at", 3 + 1 + 1, costs.halfTicksFrom(new WorldPoint(104, 100, 0)));
		assertEquals(List.of(new WorldPoint(104, 100, 0), dearEnd, cheapEnd), course.getStretches().get(0).getTiles());
		assertEquals("the walk's own time, without what the end began at", 4, course.halfTicks());
	}

	@Test
	public void aCourseOnFootAddsUpToTheCostAndTakesOnlyStepsTheMapAllows()
	{
		WalkCosts costs = settled(new Flood(FloodTest.MAP, FloodTest.NO_ROWS).to(oneTile(100, 100)));

		for (WorldPoint from : List.of(new WorldPoint(104, 100, 0), new WorldPoint(102, 102, 0), new WorldPoint(103, 101, 0)))
		{
			Course course = costs.courseFrom(from).orElseThrow();

			assertEquals(costs.from(from.getX(), from.getY(), 0), course.halfTicks());
			assertEquals(1, course.getStretches().size());
			assertEveryStepIsAllowed(course.getStretches().get(0), FloodTest.MAP);
		}
	}

	@Test
	public void aDoubleDoorIsWalkedStraightThroughSinceADiagonalStepPastItsLeavesOpensItToo()
	{
		CollisionMap map = HandDrawnMap.at(100, 100, 0,
			"+-+-+-+",
			"|. . .|",
			"+ + + +",
			"|. . .|",
			"+ + + +",
			"|. . .|",
			"+D+D+-+",
			"|. .|.|",
			"+-+-+-+");
		WalkCosts costs = settled(new Flood(map, FloodTest.NO_ROWS).to(oneTile(101, 102)));

		assertEquals("the doorway and a step", 3 + 1, costs.halfTicksFrom(new WorldPoint(101, 100, 0)));
		assertEquals(List.of(new WorldPoint(101, 100, 0), new WorldPoint(101, 101, 0), new WorldPoint(101, 102, 0)),
			costs.courseFrom(new WorldPoint(101, 100, 0)).orElseThrow().getStretches().get(0).getTiles());
	}

	@Test
	public void thereIsNoCourseFromWhereTheFloodDidNotReachAndOneFromBesideATileThatCannotBeStoodOn()
	{
		WalkCosts costs = settled(new Flood(FloodTest.MAP, FloodTest.NO_ROWS).to(oneTile(100, 100)));

		assertEquals("a room with no way in", Optional.empty(), costs.courseFrom(new WorldPoint(104, 102, 0)));
		Course fromTheChestsTile = costs.courseFrom(new WorldPoint(102, 101, 0)).orElseThrow();
		assertEquals("from the cheapest tile beside it", new WorldPoint(101, 100, 0), fromTheChestsTile.getStretches().get(0).getTiles().get(0));
		assertEquals(List.of(), costs.courseFrom(new WorldPoint(100, 100, 0)).orElseThrow().getStretches());
	}

	@Test
	public void aPlayerWhoMeetsEveryNeedWalksThroughTheGuildDoorAndRidesTheRing()
	{
		WalkCosts costs = settled(new Flood(FloodWithRowsTest.MAP, FloodWithRowsTest.rowsOpenTo("maxed")).to(FloodWithRowsTest.tile(107)));

		Course course = costs.courseFrom(new WorldPoint(103, 100, 0)).orElseThrow();

		assertEquals(costs.from(103, 100, 0), course.halfTicks());
		assertEquals(2, course.getStretches().size());
		Course.Stretch walk = course.getStretches().get(0);
		assertEquals(xOf(walk.getTiles()), List.of(103, 102, 101, 100));
		assertEquals(List.of("Open Guild door at 102"), namedWithTheirTiles(walk.getCrossings()));
		assertEveryStepIsAllowed(walk, FloodWithRowsTest.MAP);
		Course.Stretch ride = course.getStretches().get(1);
		assertEquals("Fairy ring", ride.getMove().getName());
		assertEquals(List.of(100, 107), xOf(ride.getTiles()));
		assertEquals("the ring landed on is the one at the area", FloodWithRowsTest.tile(107), ride.getMove().getLanding());
	}

	@Test
	public void aPlayerWhoLacksTheLevelTakesTheDropAndTheDoorway()
	{
		WalkCosts costs = settled(new Flood(FloodWithRowsTest.MAP, FloodWithRowsTest.rowsOpenTo("new")).to(FloodWithRowsTest.tile(105)));

		Course course = costs.courseFrom(new WorldPoint(103, 100, 0)).orElseThrow();

		assertEquals(costs.from(103, 100, 0), course.halfTicks());
		Course.Stretch walk = course.getStretches().get(0);
		assertEquals(List.of(103, 104, 105), xOf(walk.getTiles()));
		assertEquals(List.of("Jump-down Ledge at 103"), namedWithTheirTiles(walk.getCrossings()));
		assertEveryStepIsAllowed(walk, FloodWithRowsTest.MAP);
	}

	@Test
	public void theCourseOutwardToTheNearestTileThatWillDoIsTheCourseBackToItTurnedRound()
	{
		Flood forTheMaxed = new Flood(FloodWithRowsTest.MAP, FloodWithRowsTest.rowsOpenTo("maxed"));
		Flood forTheNew = new Flood(FloodWithRowsTest.MAP, FloodWithRowsTest.rowsOpenTo("new"));
		WorldPoint start = new WorldPoint(103, 100, 0);

		assertEquals("through the guild door and by the ring",
			settled(forTheMaxed.to(FloodWithRowsTest.tile(107))).courseFrom(start), forTheMaxed.from(start, tile -> tile.getX() == 107));
		assertEquals("down the drop, which is taken on its upper tile",
			settled(forTheNew.to(FloodWithRowsTest.tile(105))).courseFrom(start), forTheNew.from(start, tile -> tile.getX() == 105));
		assertEquals("a drop is never followed up", Optional.empty(),
			forTheNew.from(new WorldPoint(104, 100, 0), tile -> tile.getX() == 103));
	}

	/** A course is read only from what the flood was spread to. */
	private static WalkCosts settled(WalkCosts costs)
	{
		costs.settleTo(WalkCosts.EVERY_COST);
		return costs;
	}

	/** Two tiles in a row are a step the map allows, or the two ends of a crossing taken at the first. */
	private static void assertEveryStepIsAllowed(Course.Stretch walk, CollisionMap map)
	{
		List<WorldPoint> tiles = walk.getTiles();
		for (int place = 1; place < tiles.size(); place++)
		{
			WorldPoint from = tiles.get(place - 1);
			WorldPoint to = tiles.get(place);
			boolean byACrossing = walk.getCrossings().stream().anyMatch(crossing -> crossing.getTakenAt().equals(from)
				&& crossing.getRow().getLanding().contains(to));
			assertTrue("from " + from + " to " + to, byACrossing || isAStepTheMapAllows(from, to, map));
		}
	}

	private static boolean isAStepTheMapAllows(WorldPoint from, WorldPoint to, CollisionMap map)
	{
		for (int step = 0; step < Flood.STEP_X.length; step++)
		{
			if (from.dx(Flood.STEP_X[step]).dy(Flood.STEP_Y[step]).equals(to))
			{
				return (map.stepsFrom(from.getX(), from.getY(), from.getPlane()) & 1 << step) != 0;
			}
		}
		return false;
	}

	private static List<Integer> xOf(List<WorldPoint> tiles)
	{
		return tiles.stream().map(WorldPoint::getX).collect(Collectors.toList());
	}

	private static List<String> namedWithTheirTiles(List<Course.Crossing> crossings)
	{
		return crossings.stream()
			.map(crossing -> crossing.getRow().getName() + " at " + crossing.getTakenAt().getX())
			.collect(Collectors.toList());
	}

	private static Area oneTile(int x, int y)
	{
		return new Area(List.of(new Rectangle(x, y, x, y, 0)));
	}
}
