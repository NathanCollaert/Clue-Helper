package com.cluehelper.route;

import static org.junit.Assert.assertEquals;

import com.cluehelper.model.Condition;
import com.cluehelper.model.Transport;
import com.cluehelper.travel.Flood;
import com.cluehelper.travel.FloodWithRowsTest;
import com.cluehelper.travel.WalkCosts;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

/** On the hand-drawn map of four rooms in a row, joined only by a door, a drop and fairy rings. */
public class RouteSearchTest
{
	private static final WorldPoint IN_THE_SECOND_ROOM = new WorldPoint(103, 100, 0);
	private static final int LAST_ROOM = 108;
	private static final List<Condition.Has> A_LAW_RUNE = List.of(new Condition.Has(List.of(563), null, 1, false, false));

	private final WalkCosts toTheLastRoom = new Flood(FloodWithRowsTest.MAP, FloodWithRowsTest.rowsOpenTo("maxed")).to(FloodWithRowsTest.tile(LAST_ROOM));

	@Test
	public void aTeleportIsTakenWhenItAndTheCourseFromItsLandingAreQuickerThanTheCourseOnFoot()
	{
		Transport slowTeleport = teleport("Slow teleport", 107, 20, null);
		Transport quickTeleport = teleport("Quick teleport", 107, 1, null);

		Route onFoot = RouteSearch.quickest(IN_THE_SECOND_ROOM, List.of(slowTeleport), toTheLastRoom).orElseThrow();
		Route byTeleport = RouteSearch.quickest(IN_THE_SECOND_ROOM, List.of(slowTeleport, quickTeleport), toTheLastRoom).orElseThrow();

		assertEquals("through the door, by the ring, and a step", List.of("Open Guild door", "Fairy ring"), namesOf(onFoot));
		assertEquals(toTheLastRoom.halfTicksFrom(IN_THE_SECOND_ROOM), onFoot.halfTicks());
		assertEquals(List.of("Quick teleport"), namesOf(byTeleport));
		assertEquals("the teleport's tick and the step from its landing", 2 + toTheLastRoom.from(107, 100, 0), byTeleport.halfTicks());
	}

	@Test
	public void ofEquallyQuickRoutesTheOneThatUsesNothingUpIsTakenAndThenTheFirstByNameWhateverTheOrderGiven()
	{
		Transport usesARune = teleport("A spell", 107, 1, A_LAW_RUNE);
		Transport cape = teleport("Cape", 107, 1, null);
		Transport amulet = teleport("Amulet", 107, 1, null);

		assertEquals(List.of("Amulet"), namesOf(RouteSearch.quickest(IN_THE_SECOND_ROOM, List.of(usesARune, cape, amulet), toTheLastRoom).orElseThrow()));
		assertEquals(List.of("Amulet"), namesOf(RouteSearch.quickest(IN_THE_SECOND_ROOM, List.of(amulet, cape, usesARune), toTheLastRoom).orElseThrow()));
	}

	@Test
	public void thereIsNoRouteWhereNeitherTheStartNorALandingReachesTheArea()
	{
		WalkCosts forAPlayerTheDoorIsShutTo = new Flood(FloodWithRowsTest.MAP, FloodWithRowsTest.rowsOpenTo("new")).to(FloodWithRowsTest.tile(100));
		Transport intoTheThirdRoom = teleport("Teleport", 105, 1, null);

		assertEquals(Optional.empty(), RouteSearch.quickest(IN_THE_SECOND_ROOM, List.of(intoTheThirdRoom), forAPlayerTheDoorIsShutTo));
	}

	private static Transport teleport(String name, int landsOnX, int ticks, List<Condition.Has> usesUp)
	{
		return new Transport(name, null, null, FloodWithRowsTest.tile(landsOnX), null, null, null, 0, ticks, usesUp, false);
	}

	private static List<String> namesOf(Route route)
	{
		return route.rows().stream().map(Transport::getName).collect(Collectors.toList());
	}
}
