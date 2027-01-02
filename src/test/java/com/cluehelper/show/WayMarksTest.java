package com.cluehelper.show;

import static org.junit.Assert.assertEquals;

import com.cluehelper.travel.Walks;
import com.google.inject.Guice;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import net.runelite.api.coords.*;
import org.junit.*;

/** On the walk into the hairdresser's in Falador, whose own tile is the last of it. */
public class WayMarksTest
{
	private static final List<WorldPoint> WALK = List.of(at(2953, 3379), at(2952, 3379), at(2951, 3379), at(2950, 3379), at(2949, 3379), at(2948, 3379),
		at(2947, 3379), at(2946, 3379), at(2945, 3380), at(2944, 3381));

	private static final int NEAR_THE_WAY = 15;

	private static Walks walks;

	@BeforeClass
	public static void readTheMap()
	{
		ScheduledExecutorService atOnce = (ScheduledExecutorService) Proxy.newProxyInstance(WayMarksTest.class.getClassLoader(),
			new Class<?>[]{ScheduledExecutorService.class}, (proxy, method, arguments) ->
			{
				((Runnable) arguments[0]).run();
				return null;
			});
		walks = Guice.createInjector(binder -> binder.bind(ScheduledExecutorService.class).toInstance(atOnce)).getInstance(Walks.class);
		walks.load();
	}

	@Test
	public void theWayGoesStraightToThePersonAndNotPastThem()
	{
		List<WorldPoint> straight = new ArrayList<>(WALK.subList(0, 8));
		straight.addAll(List.of(at(2945, 3379), at(2945, 3378)));
		assertEquals(straight, WayMarks.ledTo(at(2945, 3378), WALK, walks, NEAR_THE_WAY));
	}

	@Test
	public void theLineEndsAtThePersonAsDrawnAndNotAtATileTheyAreNotAtYet()
	{
		List<LocalPoint> tiles = List.of(new LocalPoint(1000, 0, -1), new LocalPoint(872, 0, -1), new LocalPoint(744, 0, -1), new LocalPoint(616, 0, -1));
		LocalPoint justSetOff = new LocalPoint(740, 0, -1);
		LocalPoint nearlyThere = new LocalPoint(640, 0, -1);
		assertEquals(List.of(tiles.get(0), tiles.get(1), justSetOff), WayMarks.cutShortAt(justSetOff, tiles));
		assertEquals(List.of(tiles.get(0), tiles.get(1), tiles.get(2), nearlyThere), WayMarks.cutShortAt(nearlyThere, tiles));
	}

	@Test
	public void theWayComesStraightAtAPersonOnTheWalkAndNotSlantwise()
	{
		List<WorldPoint> fromTheSouth = new ArrayList<>(WALK.subList(0, 8));
		fromTheSouth.addAll(List.of(at(2945, 3379), at(2944, 3380), at(2944, 3381)));
		assertEquals(fromTheSouth, WayMarks.ledTo(at(2944, 3381), WALK, walks, NEAR_THE_WAY));
		assertEquals(WALK.subList(0, 7), WayMarks.ledTo(at(2947, 3379), WALK, walks, NEAR_THE_WAY));
	}

	@Test
	public void onceAtThePlaceTheWayGoesFromThePlayerToThePerson()
	{
		assertEquals(List.of(at(2944, 3381), at(2944, 3380), at(2943, 3379), at(2943, 3378)), WayMarks.ledTo(at(2943, 3378), List.of(at(2944, 3381)), walks, NEAR_THE_WAY));
	}

	@Test
	public void theWalkStaysAsItIsWhereThePersonIsShutInOrFarFromIt()
	{
		WorldPoint behindTheCounterOfTheBank = at(2945, 3366);
		List<WorldPoint> toTheCounter = List.of(at(2945, 3370), at(2945, 3369), at(2945, 3368));
		assertEquals(toTheCounter, WayMarks.ledTo(behindTheCounterOfTheBank, toTheCounter, walks, NEAR_THE_WAY));
		assertEquals(WALK, WayMarks.ledTo(at(2965, 3400), WALK, walks, NEAR_THE_WAY));
		assertEquals(WALK, WayMarks.ledTo(new WorldPoint(2944, 3381, 1), WALK, walks, NEAR_THE_WAY));
	}

	@Test
	public void theWayBeginsAtThePlayerWhoLandedBesideTheWalk()
	{
		List<WorldPoint> walk = List.of(at(2964, 3378), at(2963, 3379), at(2962, 3380), at(2961, 3380));
		assertEquals(List.of(at(2964, 3380), at(2963, 3380), at(2962, 3380), at(2961, 3380)), WayMarks.ledFrom(at(2964, 3380), walk, walk.get(3), walks));
		assertEquals(walk, WayMarks.ledFrom(at(2964, 3378), walk, walk.get(3), walks));
	}

	private static WorldPoint at(int x, int y)
	{
		return new WorldPoint(x, y, 0);
	}
}
