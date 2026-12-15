package com.cluehelper.travel;

import static com.cluehelper.travel.CollisionMap.EAST;
import static com.cluehelper.travel.CollisionMap.NORTH;
import static com.cluehelper.travel.CollisionMap.NORTH_EAST;
import static com.cluehelper.travel.CollisionMap.NORTH_WEST;
import static com.cluehelper.travel.CollisionMap.SOUTH;
import static com.cluehelper.travel.CollisionMap.WEST;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class CollisionMapTest
{
	// Tiles 62 and 63 lie in one region, 64 and 65 in the next: the wall and the door stand on or past the border.
	private static final CollisionMap MAP = HandDrawnMap.at(62, 10, 0,
		"+-+-+-+-+",
		"|. . . .|",
		"+ + +D+-+",
		"|. .|.|#|",
		"+ + + +-+",
		"|. . . .|",
		"+-+-+-+-+");

	@Test
	public void everyEdgeReadsAsDrawnAlsoAcrossTheBorderOfTwoRegions()
	{
		assertEquals(NORTH | NORTH_EAST | EAST, MAP.stepsFrom(62, 10, 0));
		assertEquals(NORTH | EAST | WEST, MAP.stepsFrom(64, 10, 0));
		assertEquals(NORTH | SOUTH, MAP.stepsFrom(64, 11, 0));
		assertEquals(NORTH | SOUTH | WEST, MAP.stepsFrom(63, 11, 0) & (NORTH | EAST | SOUTH | WEST));
	}

	@Test
	public void aDiagonalStepPastACornerIsRefused()
	{
		assertEquals(NORTH | EAST | WEST | NORTH_WEST, MAP.stepsFrom(63, 10, 0));
	}

	@Test
	public void aDoorIsOpenAndSaidFromBothItsSides()
	{
		assertEquals(NORTH | EAST | WEST, MAP.walls(64, 11, 0));
		assertEquals(NORTH | SOUTH, MAP.walls(64, 12, 0));
		assertEquals(EAST, MAP.walls(63, 11, 0));
		assertEquals(0, MAP.walls(63, 10, 0));
	}

	@Test
	public void onlyATileWithAnOpenEdgeCanBeStoodOn()
	{
		assertTrue(MAP.canStandOn(65, 10, 0));
		assertFalse(MAP.canStandOn(65, 11, 0));
		assertFalse("in a region of the map, outside the drawing", MAP.canStandOn(61, 10, 0));
		assertFalse("a plane its region does not hold", MAP.canStandOn(62, 10, 1));
		assertFalse("a region the map does not hold", MAP.canStandOn(6400, 6400, 0));
		assertFalse("off the world", MAP.canStandOn(-1, 10, 0));
	}
}
