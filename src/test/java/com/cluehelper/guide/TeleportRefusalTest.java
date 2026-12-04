package com.cluehelper.guide;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.ArrayList;
import java.util.List;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

/** A misread refusal silently stops the guide offering a teleport that works. */
public class TeleportRefusalTest
{
	private static final String ROW = "Varrock Teleport";
	private static final int CLICK_TICK = 10;
	private static final WorldPoint CLICKED = new WorldPoint(3200, 3200, 0);

	private final TravelWatcher.TeleportRefusal refusal = new TravelWatcher.TeleportRefusal();

	@Test
	public void refusedOnlyWhenTheLineFollowsTheClickAndThePlayerStays()
	{
		Object[][] cases = {
			{"refused", 1, ROW, CLICKED, true, ROW},
			{"refused on the click's tick", 0, ROW, CLICKED, true, ROW},
			{"a step aside still stays", 1, ROW, CLICKED.dx(2), true, ROW},
			{"the line two ticks late", 2, ROW, CLICKED, true, null},
			{"teleported", 1, ROW, CLICKED.dx(20), true, null},
			{"another floor", 1, ROW, CLICKED.dz(1), true, null},
			{"another current row", 1, "Lumbridge Teleport", CLICKED, true, null},
			{"animating", 1, ROW, CLICKED, false, null},
			{"position unknown", 1, ROW, null, true, null},
		};
		List<String> failures = new ArrayList<>();
		for (Object[] c : cases)
		{
			TravelWatcher.TeleportRefusal machine = new TravelWatcher.TeleportRefusal();
			machine.clicked(CLICK_TICK, CLICKED);
			int lineTick = CLICK_TICK + (int) c[1];
			machine.onGameLine(ROW, lineTick);
			String refused = machine.refused(lineTick + 3, (String) c[2], (WorldPoint) c[3], (boolean) c[4]);
			if (!String.valueOf(c[5]).equals(String.valueOf(refused)))
			{
				failures.add(c[0] + ": expected " + c[5] + ", got " + refused);
			}
		}
		assertEquals("", String.join("\n", failures));
	}

	@Test
	public void answersOnceFromItsCheckTick()
	{
		refusal.clicked(CLICK_TICK, CLICKED);
		refusal.onGameLine(ROW, CLICK_TICK + 1);
		assertNull(refusal.refused(CLICK_TICK + 3, ROW, CLICKED, true));
		assertEquals(ROW, refusal.refused(CLICK_TICK + 4, ROW, CLICKED, true));
		assertNull(refusal.refused(CLICK_TICK + 5, ROW, CLICKED, true));
	}

	@Test
	public void clearForgetsTheSuspectRow()
	{
		refusal.clicked(CLICK_TICK, CLICKED);
		refusal.onGameLine(ROW, CLICK_TICK);
		refusal.clear();
		assertNull(refusal.refused(CLICK_TICK + 3, ROW, CLICKED, true));
	}
}
