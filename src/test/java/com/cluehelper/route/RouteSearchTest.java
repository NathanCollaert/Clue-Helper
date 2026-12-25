package com.cluehelper.route;

import static org.junit.Assert.assertEquals;

import com.cluehelper.model.Transport;
import com.cluehelper.travel.Course;
import com.cluehelper.travel.Flood;
import com.cluehelper.travel.Transports;
import com.cluehelper.travel.FloodWithRowsTest;
import com.cluehelper.travel.WalkCosts;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

/** On the hand-drawn map of four rooms in a row, joined only by a door, a drop and fairy rings. */
public class RouteSearchTest
{
	private static final WorldPoint IN_THE_SECOND_ROOM = new WorldPoint(103, 100, 0);
	private static final int LAST_ROOM = 108;
	private static final int NO_FEE = 0;
	private static final int FEE_OF_A_SPELL = 3;
	private static final ToIntFunction<Transport> SAVING_NOTHING = row -> 0;
	private static final List<Transport> FOLLOWING_NOTHING = null;

	private final WalkCosts toTheLastRoom = new Flood(FloodWithRowsTest.MAP, FloodWithRowsTest.rowsOpenTo("maxed")).to(FloodWithRowsTest.tile(LAST_ROOM));

	@Test
	public void aTeleportIsTakenWhenItAndTheCourseFromItsLandingAreQuickerThanTheCourseOnFoot()
	{
		Transport slowTeleport = teleport("Slow teleport", 107, 20, NO_FEE);
		Transport quickTeleport = teleport("Quick teleport", 107, 1, NO_FEE);

		Route onFoot = RouteSearch.quickest(startWith(List.of(slowTeleport)), toTheLastRoom, SAVING_NOTHING, FOLLOWING_NOTHING).orElseThrow();
		Route byTeleport = RouteSearch.quickest(startWith(List.of(slowTeleport, quickTeleport)), toTheLastRoom, SAVING_NOTHING, FOLLOWING_NOTHING).orElseThrow();

		assertEquals("through the door, by the ring, and a step", List.of("Open Guild door", "Fairy ring"), namesOf(onFoot));
		assertEquals(toTheLastRoom.halfTicksFrom(IN_THE_SECOND_ROOM), onFoot.halfTicks());
		assertEquals(List.of("Quick teleport"), namesOf(byTeleport));
		assertEquals("the teleport's tick and the step from its landing", 2 + toTheLastRoom.from(107, 100, 0), byTeleport.halfTicks());
	}

	@Test
	public void ofEquallyQuickRoutesTheOneWithNoFeeIsTakenAndThenTheFirstByNameWhateverTheOrderGiven()
	{
		Transport usesARune = teleport("A spell", 107, 1, FEE_OF_A_SPELL);
		Transport cape = teleport("Cape", 107, 1, NO_FEE);
		Transport amulet = teleport("Amulet", 107, 1, NO_FEE);

		assertEquals(List.of("Amulet"), namesOf(RouteSearch.quickest(startWith(List.of(usesARune, cape, amulet)), toTheLastRoom, SAVING_NOTHING, FOLLOWING_NOTHING).orElseThrow()));
		assertEquals(List.of("Amulet"), namesOf(RouteSearch.quickest(startWith(List.of(amulet, cape, usesARune)), toTheLastRoom, SAVING_NOTHING, FOLLOWING_NOTHING).orElseThrow()));
	}

	@Test
	public void whereConsumablesAreSavedASlowerTeleportWithNoFeeIsTakenAndItsTimeIsItsOwn()
	{
		Transport tablet = teleport("Tablet", 107, 1, 2 * FEE_OF_A_SPELL);
		Transport cape = teleport("Cape", 107, 3, NO_FEE);
		RouteSearch.Start start = startWith(List.of(tablet, cape));

		Route savingNothing = RouteSearch.quickest(start, toTheLastRoom, SAVING_NOTHING, FOLLOWING_NOTHING).orElseThrow();
		Route saving = RouteSearch.quickest(start, toTheLastRoom, Transport::getFee, FOLLOWING_NOTHING).orElseThrow();

		assertEquals(List.of("Tablet"), namesOf(savingNothing));
		assertEquals(List.of("Cape"), namesOf(saving));
		assertEquals("the cape's three ticks and the step from its landing, and no fee", 6 + toTheLastRoom.from(107, 100, 0), saving.halfTicks());
	}

	@Test
	public void thereIsNoRouteWhereNeitherTheStartNorALandingReachesTheArea()
	{
		WalkCosts forAPlayerTheDoorIsShutTo = new Flood(FloodWithRowsTest.MAP, FloodWithRowsTest.rowsOpenTo("new")).to(FloodWithRowsTest.tile(100));
		Transport intoTheThirdRoom = teleport("Teleport", 105, 1, NO_FEE);

		assertEquals(Optional.empty(), RouteSearch.quickest(startWith(List.of(intoTheThirdRoom)), forAPlayerTheDoorIsShutTo, SAVING_NOTHING, FOLLOWING_NOTHING));
	}

	@Test
	public void deepInTheWildernessATeleportIsTakenAfterTheWalkOutAndASecondWhereTheFirstLands()
	{
		Transport toTheThirdRoom = teleport("Works to level 30", 105, 1, NO_FEE);
		Transport toTheLastRoom = teleport("Works to level 20", 107, 1, NO_FEE);
		Course aTickOut = new Course(List.of(new Course.Stretch(List.of(IN_THE_SECOND_ROOM, IN_THE_SECOND_ROOM.dx(-1)), 2, null, List.of())));
		RouteSearch.Start atLevel40 = new RouteSearch.Start(IN_THE_SECOND_ROOM, 40,
			List.of(usableTo(toTheThirdRoom, 30), usableTo(toTheLastRoom, 20)),
			List.of(new RouteSearch.WayOut(aTickOut, 30)), Map.of(toTheThirdRoom, List.of(772)));

		Route route = RouteSearch.quickest(atLevel40, this.toTheLastRoom, SAVING_NOTHING, FOLLOWING_NOTHING).orElseThrow();

		assertEquals("no walk leads to level 20, so the second works only where the first lands",
			List.of("Works to level 30", "Works to level 20"), namesOf(route));
		assertEquals("the walk out is the first stretch", aTickOut.getStretches().get(0), route.getStretches().get(0));
		assertEquals("taken where the walk out ends", IN_THE_SECOND_ROOM.dx(-1), route.getStretches().get(1).getTiles().get(0));
		assertEquals("the walk, a tick to put on, each teleport's tick and the step from the last landing",
			2 + 2 + 2 + 2 + this.toTheLastRoom.from(107, 100, 0), route.halfTicks());
		assertEquals(Map.of(toTheThirdRoom, List.of(772)), route.getToPutOn());
	}

	@Test
	public void ofEquallyQuickTeleportsBeforeAnotherTheOneWithNoFeeIsTaken()
	{
		Transport spendsARune = teleport("A hop that spends", 105, 1, FEE_OF_A_SPELL);
		Transport spendsNothing = teleport("B hop that is free", 105, 1, NO_FEE);
		Transport toTheLastRoom = teleport("Works outside only", 107, 1, NO_FEE);
		RouteSearch.Start atLevel10 = new RouteSearch.Start(IN_THE_SECOND_ROOM, 10,
			List.of(usableTo(spendsARune, 20), usableTo(spendsNothing, 20), usableTo(toTheLastRoom, 0)), List.of(), Map.of());

		Route route = RouteSearch.quickest(atLevel10, this.toTheLastRoom, SAVING_NOTHING, FOLLOWING_NOTHING).orElseThrow();

		assertEquals(List.of("B hop that is free", "Works outside only"), namesOf(route));
	}

	@Test
	public void aFollowedTeleportIsKeptWhileTheBestIsNoMoreThanFiveTicksQuickerAndLeftBeyondThatOrWhenItIsGone()
	{
		Transport quick = teleport("Quick", 107, 1, NO_FEE);
		Transport fiveTicksSlower = teleport("Five ticks slower", 107, 6, NO_FEE);
		Transport sixTicksSlower = teleport("Six ticks slower", 107, 7, NO_FEE);

		assertEquals(List.of("Five ticks slower"), namesOf(RouteSearch.quickest(startWith(List.of(quick, fiveTicksSlower)),
			toTheLastRoom, SAVING_NOTHING, List.of(fiveTicksSlower)).orElseThrow()));
		assertEquals(List.of("Quick"), namesOf(RouteSearch.quickest(startWith(List.of(quick, sixTicksSlower)),
			toTheLastRoom, SAVING_NOTHING, List.of(sixTicksSlower)).orElseThrow()));
		assertEquals("a followed teleport the player no longer has", List.of("Quick"), namesOf(RouteSearch.quickest(startWith(List.of(quick)),
			toTheLastRoom, SAVING_NOTHING, List.of(fiveTicksSlower)).orElseThrow()));
	}

	private static RouteSearch.Start startWith(List<Transport> teleports)
	{
		return new RouteSearch.Start(IN_THE_SECOND_ROOM, 0, teleports.stream().map(teleport -> usableTo(teleport, 0)).collect(Collectors.toList()),
			List.of(), Map.of());
	}

	private static Transports.Usable usableTo(Transport teleport, int wildernessLevel)
	{
		return new Transports.Usable(teleport, true, wildernessLevel, 0, false);
	}

	private static Transport teleport(String name, int landsOnX, int ticks, int fee)
	{
		return new Transport(name, null, null, null, FloodWithRowsTest.tile(landsOnX), null, null, null, 0, 0, ticks, null, null, fee, null, null);
	}

	private static List<String> namesOf(Route route)
	{
		return route.rows().stream().map(Transport::getName).collect(Collectors.toList());
	}
}
