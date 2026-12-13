package com.cluehelper.model;

import com.cluehelper.model.Area.Rectangle;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.runelite.api.coords.WorldPoint;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class AreaTest
{
	private static final Area ONE_TILE = new Area(List.of(new Rectangle(10, 10, 10, 10, 0)));
	private static final Area FIVE_BY_FOUR = new Area(List.of(new Rectangle(10, 10, 14, 13, 0)));
	// A bar of nine by three with a post of three by five on its west end: 42 tiles.
	private static final Area L_SHAPE = new Area(List.of(
		new Rectangle(0, 0, 8, 2, 0),
		new Rectangle(0, 3, 2, 7, 0)));
	private static final Area TWO_THAT_OVERLAP = new Area(List.of(
		new Rectangle(0, 0, 3, 3, 0),
		new Rectangle(2, 2, 5, 5, 0)));
	private static final Area ON_TWO_PLANES = new Area(List.of(
		new Rectangle(0, 0, 2, 2, 0),
		new Rectangle(0, 0, 2, 2, 1)));

	@Test
	public void containsItsTilesOnItsPlaneOnly()
	{
		assertTrue(FIVE_BY_FOUR.contains(new WorldPoint(10, 10, 0)));
		assertTrue(FIVE_BY_FOUR.contains(new WorldPoint(14, 13, 0)));
		assertFalse(FIVE_BY_FOUR.contains(new WorldPoint(15, 13, 0)));
		assertFalse(FIVE_BY_FOUR.contains(new WorldPoint(14, 14, 0)));
		assertFalse(FIVE_BY_FOUR.contains(new WorldPoint(9, 10, 0)));
		assertFalse(FIVE_BY_FOUR.contains(new WorldPoint(12, 12, 1)));

		assertTrue(L_SHAPE.contains(new WorldPoint(8, 0, 0)));
		assertTrue(L_SHAPE.contains(new WorldPoint(0, 7, 0)));
		assertFalse(L_SHAPE.contains(new WorldPoint(3, 3, 0)));

		assertTrue(ON_TWO_PLANES.contains(new WorldPoint(1, 1, 1)));
		assertFalse(ON_TWO_PLANES.contains(new WorldPoint(1, 1, 2)));
	}

	@Test
	public void edgeTilesLeaveOutWhatLiesInside()
	{
		assertEquals(Set.of(new WorldPoint(10, 10, 0)), edgeOf(ONE_TILE));

		Set<WorldPoint> edge = edgeOf(FIVE_BY_FOUR);
		assertEquals(14, edge.size());
		assertFalse(edge.contains(new WorldPoint(11, 11, 0)));
		assertTrue(edge.contains(new WorldPoint(14, 12, 0)));

		Set<WorldPoint> edgeOfL = edgeOf(L_SHAPE);
		assertEquals(29, edgeOfL.size());
		// Where the post stands on the bar, the bar's top row is inside.
		assertFalse(edgeOfL.contains(new WorldPoint(1, 2, 0)));
		assertFalse(edgeOfL.contains(new WorldPoint(2, 2, 0)));
		assertTrue(edgeOfL.contains(new WorldPoint(3, 2, 0)));
		assertTrue(edgeOfL.contains(new WorldPoint(2, 3, 0)));

		// 28 tiles; the four in the middle of each square and the two other shared tiles are inside.
		assertEquals(18, edgeOf(TWO_THAT_OVERLAP).size());
		assertEquals(16, edgeOf(ON_TWO_PLANES).size());
	}

	@Test
	public void edgeTilesNameNoTileTwice()
	{
		assertEquals(edgeOf(TWO_THAT_OVERLAP).size(), TWO_THAT_OVERLAP.edgeTiles().size());
	}

	private static Set<WorldPoint> edgeOf(Area area)
	{
		return new HashSet<>(area.edgeTiles());
	}
}
