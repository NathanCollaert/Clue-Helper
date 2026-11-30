package com.cluehelper.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.cluehelper.player.PositionRules;
import java.util.List;
import net.runelite.api.coords.WorldPoint;

/**
 * What every planned route must hold whatever the account: each row it uses is available and paid for
 * ({@link SpendCheck}), its legs chain, it banks exactly when it has a bank stop, and an avoided Wilderness gets no
 * landing unless the step is there, only a way through it reaches the step, or the player starts in it. The legs' ticks need not add up to the route's: the
 * route also counts what no leg shows, such as the withdraw at a bank.
 */
public final class RouteCheck
{
	private RouteCheck()
	{
	}

	/** The planner's note for a target outside the Wilderness that only a way through it reaches: the lair under it. */
	private static final String THROUGH_WILDERNESS = "only reachable through the Wilderness";

	/** The plan's best route, when it has one. */
	public static void assertSound(PlanInput input, Plan plan)
	{
		Route route = plan.getBest();
		if (route == null)
		{
			return;
		}
		String where = input.getStep().getKey() + ": " + route.describe();
		SpendCheck.assertWithinMeans(input, route);
		List<Leg> legs = route.getLegs();
		for (int i = 1; i < legs.size(); i++)
		{
			assertEquals(where + ": leg " + i + " starts where leg " + (i - 1) + " ends", legs.get(i - 1).getTo(), legs.get(i).getFrom());
		}
		boolean bankLeg = legs.stream().anyMatch(leg -> leg.getKind() == Leg.Kind.BANK);
		assertEquals(where + ": banked exactly with a bank stop or at an open bank", route.isBanked(), bankLeg || route.isOpenBankStart());
		boolean wildernessAllowed = isWilderness(input.getStart().getTile()) || THROUGH_WILDERNESS.equals(plan.getNote())
			|| input.getStep().getTargets().stream().anyMatch(RouteCheck::isWilderness);
		if (input.getSettings().isAvoidWilderness() && !wildernessAllowed)
		{
			assertTrue(where + ": lands in the Wilderness", legs.stream().filter(Leg::isTransport).noneMatch(leg -> isWilderness(leg.getTo())));
		}
	}

	private static boolean isWilderness(WorldPoint tile)
	{
		return PositionRules.wildernessLevel(tile) > 0;
	}
}
