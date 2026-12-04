package com.cluehelper.link;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import com.google.gson.Gson;
import java.util.stream.Stream;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

public class ThreeStepSwapTest
{
	private static final WorldPoint TILE = new WorldPoint(2934, 3280, 0);

	/** Read as the profile stores them, so the test needs no setter on the clue. */
	private static ThreeStepSwap.Clue onFloor(WorldPoint tile, int ticksLeft)
	{
		String json = String.format("{\"place\":\"FLOOR\",\"tile\":{\"x\":%d,\"y\":%d,\"plane\":%d},\"ticksLeft\":%d}",
			tile.getX(), tile.getY(), tile.getPlane(), ticksLeft);
		return new Gson().fromJson(json, ThreeStepSwap.Clue.class);
	}

	@Test
	public void twoCluesOnOneTileAreToldApartByTheirTimeLeft()
	{
		ThreeStepSwap.Clue droppedFirst = onFloor(TILE, 6000);
		ThreeStepSwap.Clue droppedLater = onFloor(TILE, 6011);
		ThreeStepSwap.Clue elsewhere = onFloor(TILE.dx(1), 6008);

		// The game's time left drifts by a few ticks on each scene load, so it never matches exactly
		assertSame(droppedLater, ThreeStepSwap.pickedUp(Stream.of(droppedFirst, droppedLater, elsewhere), TILE, 6008));
		assertSame(droppedFirst, ThreeStepSwap.pickedUp(Stream.of(droppedFirst, droppedLater, elsewhere), TILE, 5998));
		assertNull("a master clue that is neither of ours", ThreeStepSwap.pickedUp(Stream.of(droppedFirst, droppedLater), TILE, 3000));
		assertSame("alone on its tile, however far its time left drifted", elsewhere,
			ThreeStepSwap.pickedUp(Stream.of(droppedFirst, elsewhere), TILE.dx(1), 3000));
	}
}
