package com.cluehelper.route;

import static org.junit.Assert.assertEquals;

import com.cluehelper.player.Loadouts;
import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.step.Step;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.coords.WorldPoint;
import org.junit.BeforeClass;
import org.junit.Test;

/** A wrong route is silent: the guide just sends the player there. Every loadout, carried and banked, on a slice of steps. */
public class LoadoutRoutesTest
{
	/** About fifty of core's thousand steps, the same ones every run. */
	private static final int STEP_STRIDE = 20;
	private static final WorldPoint VARROCK_SQUARE = new WorldPoint(3213, 3424, 0);

	@BeforeClass
	public static void load() throws IOException
	{
		EdgeCaseRoutesTest.load();
	}

	@Test
	public void everyLoadoutsRoutesAreSound() throws IOException
	{
		List<Step> steps = new ArrayList<>(DriftSteps.read().values());
		PlannerSettings bankOn = PlannerSettings.builder().bankEdge(true).build();
		List<String> failures = new ArrayList<>();
		for (String name : Loadouts.NAMES)
		{
			Loadouts.Loadout loadout = Loadouts.load(name);
			PlayerSnapshot carried = Loadouts.ready(loadout.getCarried());
			PlayerSnapshot banked = loadout.getBankedSnapshot() == null ? null : Loadouts.ready(loadout.getBankedSnapshot());
			for (int i = 0; i < steps.size(); i += STEP_STRIDE)
			{
				PlanStart start = PlanStart.teleportOnly(VARROCK_SQUARE);
				check(EdgeCaseRoutesTest.input(carried, steps.get(i), start, PlannerSettings.builder().build()).build(), name, failures);
				if (banked != null)
				{
					check(EdgeCaseRoutesTest.input(carried, steps.get(i), start, bankOn).banked(banked).build(), name + " banked", failures);
				}
			}
		}
		assertEquals(failures.size() + " unsound routes", List.of(), failures);
	}

	private static void check(PlanInput input, String loadout, List<String> failures)
	{
		try
		{
			RouteCheck.assertSound(input, Planner.plan(input));
		}
		catch (AssertionError e)
		{
			failures.add(loadout + ": " + e.getMessage());
		}
	}
}
