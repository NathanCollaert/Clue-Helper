package com.cluehelper.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.MadeUpAccount;
import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Step;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.travel.Course;
import com.cluehelper.travel.UsableTransportsTest;
import java.util.*;
import java.util.stream.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.BeforeClass;
import org.junit.Test;

/** The way to the Barrows chest over the baked rows and map, with doors made up open or locked. */
public class BarrowsTunnelsTest
{
	private static final WorldPoint NORTH_OF_THE_MOUNDS = new WorldPoint(3565, 3315, 0);
	private static final WorldPoint SOUTH_EASTERN_ROOM = new WorldPoint(3568, 9677, 0);
	private static final int DOORS = VarbitID.BARROWS_DOOR_P - VarbitID.BARROWS_DOOR_A + 1;
	/** From the south-eastern room by the west and the north to the eastern one, and from there to the chest. */
	private static final Set<Integer> THE_LONG_WAY_ROUND = Set.of(VarbitID.BARROWS_DOOR_P, VarbitID.BARROWS_DOOR_B, VarbitID.BARROWS_DOOR_D,
		VarbitID.BARROWS_DOOR_F, VarbitID.BARROWS_DOOR_G, VarbitID.BARROWS_DOOR_J);
	private static final Set<Integer> EVERY_DOOR = IntStream.range(0, DOORS).mapToObj(door -> VarbitID.BARROWS_DOOR_A + door).collect(Collectors.toSet());
	private static final PlayerState PLAYER = MadeUpAccount.named("maxed").playerState();

	private static final Routes ROUTES = new Routes();
	private static Step jig;

	@BeforeClass
	public static void load() throws Exception
	{
		ROUTES.walks = JudgeComparison.loadedWalks();
		ROUTES.evaluator = new Evaluator();
		ROUTES.transports = UsableTransportsTest.loadedTransports();
		ROUTES.deathCosts = RoutesTest.costingNothing();
		ROUTES.config = new ClueHelperConfig()
		{
		};
		jig = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.filter(step -> step.getKey().startsWith("Do a jig at the barrows chest.")).findFirst().orElseThrow();
	}

	@Test
	public void theRouteGoesToTheNearestCryptNotRuledOut()
	{
		assertEquals("Dharok's crypt", cryptOf(routeFrom(NORTH_OF_THE_MOUNDS, Set.of(), EVERY_DOOR, Map.of())));
		assertEquals("Verac's crypt", cryptOf(routeFrom(NORTH_OF_THE_MOUNDS, Set.of(ObjectID.BARROW_DHAROK_SARCOPHAGUS), EVERY_DOOR, Map.of())));
		assertEquals("the only one left is the farthest", "Karil's crypt", cryptOf(routeFrom(NORTH_OF_THE_MOUNDS,
			Set.of(ObjectID.BARROW_AHRIM_SARCOPHAGUS, ObjectID.BARROW_DHAROK_SARCOPHAGUS, ObjectID.BARROW_GUTHAN_SARCOPHAGUS,
				ObjectID.BARROW_TORAG_SARCOPHAGUS, ObjectID.BARROW_VERAC_SARCOPHAGUS), EVERY_DOOR, Map.of())));
	}

	@Test
	public void aLockedDoorIsGoneThroughOnlyWithALockpick()
	{
		Map<Integer, Integer> aLockpick = Map.of(ItemID.STRANGE_OLD_LOCKPICK, 1);

		Route throughOpenDoors = routeFrom(SOUTH_EASTERN_ROOM, Set.of(), THE_LONG_WAY_ROUND, Map.of());
		Route withALockpick = routeFrom(SOUTH_EASTERN_ROOM, Set.of(), THE_LONG_WAY_ROUND, aLockpick);

		assertEquals("walked all the way, by the doors that are open", List.of(), movesOf(throughOpenDoors));
		assertEquals("a double door at each end of the six passages", 2 * THE_LONG_WAY_ROUND.size(),
			throughOpenDoors.rows().size());
		assertTrue(movesOf(withALockpick).contains("Locked door"));
		assertTrue("quicker than the way round", withALockpick.halfTicks() < throughOpenDoors.halfTicks());
		assertNull(routeFrom(SOUTH_EASTERN_ROOM, Set.of(), Set.of(), Map.of()));
	}

	private static Route routeFrom(WorldPoint tile, Set<Integer> cryptsRuledOut, Set<Integer> openDoors, Map<Integer, Integer> alsoCarried)
	{
		Map<String, Remembered.Value> remembered = new HashMap<>(PLAYER.getRemembered());
		cryptsRuledOut.forEach(sarcophagus -> remembered.put("no tunnel " + sarcophagus, new Remembered.Value(1, Remembered.Life.UNTIL_SEEN_AGAIN, 0)));
		Map<Integer, Integer> carried = new HashMap<>(PLAYER.getCarried());
		carried.put(ItemID.SPADE, 1);
		carried.putAll(alsoCarried);
		PlayerState player = PLAYER.toBuilder().tile(tile).remembered(remembered).carried(carried)
			.varbits(varbit -> EVERY_DOOR.contains(varbit) ? openDoors.contains(varbit) ? 0 : 1 : PLAYER.varbit(varbit)).build();
		return ROUTES.answerTo(ROUTES.questionOf(ROUTES.placesStillToDo(jig, player), jig.getNeeds(), player), null).getRoute();
	}

	private static String cryptOf(Route route)
	{
		return route.getStretches().stream().map(Course.Stretch::getMove).filter(move -> move != null && move.getName().equals("Mound"))
			.findFirst().orElseThrow().getDestination();
	}

	private static List<String> movesOf(Route route)
	{
		return route.getStretches().stream().map(Course.Stretch::getMove).filter(Objects::nonNull).map(move -> move.getName()).collect(Collectors.toList());
	}
}
