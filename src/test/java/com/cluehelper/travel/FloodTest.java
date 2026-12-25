package com.cluehelper.travel;

import com.cluehelper.model.Area;
import com.cluehelper.model.Area.Rectangle;
import java.util.List;
import net.runelite.api.coords.WorldPoint;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class FloodTest
{
	// A chest stands on 102 101 with a wall behind it, and the two tiles in the north-east are a room with no way in.
	static final CollisionMap MAP = HandDrawnMap.at(100, 100, 0,
		"+-+-+-+-+-+",
		"|. . .|. .|",
		"+ + +-+-+-+",
		"|. .x#x. .|",
		"+ + +x+ + +",
		"|. . . . .|",
		"+-+-+-+-+-+");
	private static final int TILES_NOT_SHUT_IN = 12;
	static final OpenRows NO_ROWS = OpenRows.of(List.of(), List.of(), row -> true, row -> row.getWalkInsideTheHouse());

	@Test
	public void aRunCostsAHalfTickATileStraightOrDiagonal()
	{
		WalkCosts costs = new Flood(MAP, NO_ROWS).to(area(100, 100, 100, 100));

		assertEquals(0, costs.from(100, 100, 0));
		assertEquals(4, costs.from(104, 100, 0));
		assertEquals(1, costs.from(101, 101, 0));
		assertEquals(TILES_NOT_SHUT_IN, costs.getTilesReached());
	}

	@Test
	public void aWalkGoesRoundAWallAndNotDiagonallyPastItsCorner()
	{
		WalkCosts costs = new Flood(MAP, NO_ROWS).to(area(100, 100, 100, 100));

		assertEquals("up the west side and along the top", 3, costs.from(102, 102, 0));
		assertEquals("round the chest by the south", 4, costs.from(103, 101, 0));
	}

	@Test
	public void whatNoWalkReachesIsNotReached()
	{
		WalkCosts costs = new Flood(MAP, NO_ROWS).to(area(100, 100, 100, 100));

		assertEquals("a room with no way in", WalkCosts.NOT_REACHED, costs.from(104, 102, 0));
		assertEquals("a tile that cannot be stood on", WalkCosts.NOT_REACHED, costs.from(102, 101, 0));
		assertEquals("another floor", WalkCosts.NOT_REACHED, costs.from(100, 100, 1));
		assertEquals("off the map", WalkCosts.NOT_REACHED, costs.from(99, 100, 0));
	}

	@Test
	public void anAreaOfSeveralTilesCostsNothingOnEachAndCountsFromTheNearest()
	{
		WalkCosts costs = new Flood(MAP, NO_ROWS).to(area(100, 100, 100, 102));

		assertEquals(0, costs.from(100, 102, 0));
		assertEquals(2, costs.from(102, 102, 0));
		assertEquals(4, costs.from(104, 100, 0));
	}

	@Test
	public void aTargetThatCannotBeStoodOnIsReachedFromBesideItAndNotThroughItsWall()
	{
		WalkCosts costs = new Flood(MAP, NO_ROWS).to(area(102, 101, 102, 101));

		assertEquals(0, costs.from(101, 101, 0));
		assertEquals(0, costs.from(103, 101, 0));
		assertEquals(0, costs.from(102, 100, 0));
		assertEquals("behind the chest's wall", 2, costs.from(102, 102, 0));
	}

	@Test
	public void aTileIsReachedOnceTheFloodIsSpreadToItsCost()
	{
		WalkCosts costs = new Flood(MAP, NO_ROWS).to(area(100, 100, 100, 100));
		WorldPoint fourSteps = new WorldPoint(104, 100, 0);

		costs.settleTo(3);
		assertEquals(WalkCosts.NOT_REACHED, costs.halfTicksFrom(fourSteps));
		costs.settleTo(4);
		assertEquals(4, costs.halfTicksFrom(fourSteps));
	}

	private static Area area(int west, int south, int east, int north)
	{
		return new Area(List.of(new Rectangle(west, south, east, north, 0)));
	}
}
