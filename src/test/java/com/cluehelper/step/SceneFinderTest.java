package com.cluehelper.step;

import static net.runelite.api.CollisionDataFlag.*;
import static org.junit.Assert.assertEquals;

import com.google.inject.Guice;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.stream.*;
import net.runelite.api.*;
import net.runelite.api.Point;
import net.runelite.api.coords.*;
import org.junit.*;

/** In two rooms with a wall between them, open at one place, and a jewellery box two tiles wide against its east side. */
public class SceneFinderTest
{
	private static final int SIZE = 104;
	private static final int LAST_WEST_OF_THE_WALL = 19;
	private static final int GAP = 15;
	private static final WorldPoint BASE = new WorldPoint(6400, 6400, 0);

	private final int[][] flags = new int[SIZE][SIZE];

	@Before
	public void buildTheRooms()
	{
		for (int[] column : flags)
		{
			Arrays.fill(column, BLOCK_MOVEMENT_FULL);
		}
		for (int x = 12; x < 28; x++)
		{
			Arrays.fill(flags[x], 8, 24, 0);
		}
		for (int y = 8; y < 24; y++)
		{
			if (y != GAP)
			{
				flags[LAST_WEST_OF_THE_WALL][y] |= BLOCK_MOVEMENT_EAST;
				flags[LAST_WEST_OF_THE_WALL + 1][y] |= BLOCK_MOVEMENT_WEST;
			}
		}
		flags[20][10] |= BLOCK_MOVEMENT_OBJECT;
		flags[20][11] |= BLOCK_MOVEMENT_OBJECT;
	}

	@Test
	public void theWalkGoesThroughTheGapAndNotToTheOtherSideOfTheWall()
	{
		List<WorldPoint> walk = walkFrom(18, 11);
		assertEquals(at(18, 11), walk.get(0));
		assertEquals(at(20, 12), walk.get(walk.size() - 1));
		assertEquals(List.of(at(19, GAP), at(20, GAP)), walk.stream().filter(tile -> tile.getY() == at(0, GAP).getY()).collect(Collectors.toList()));
	}

	@Test
	public void besideItTheWalkIsThePlayersOwnTileAndNothingLeadsOutOfAShutRoom()
	{
		assertEquals(List.of(at(21, 11)), walkFrom(21, 11));
		flags[LAST_WEST_OF_THE_WALL][GAP] |= BLOCK_MOVEMENT_EAST;
		flags[LAST_WEST_OF_THE_WALL + 1][GAP] |= BLOCK_MOVEMENT_WEST;
		assertEquals(List.of(), walkFrom(18, 11));
	}

	private List<WorldPoint> walkFrom(int x, int y)
	{
		CollisionData collision = standIn(CollisionData.class, Map.of("getFlags", flags));
		WorldView house = standIn(WorldView.class, Map.of("getCollisionMaps", new CollisionData[]{collision}, "getBaseX", BASE.getX(), "getBaseY", BASE.getY(),
			"getSizeX", SIZE, "getSizeY", SIZE, "getPlane", 0, "getId", -1));
		Player player = standIn(Player.class, Map.of("getWorldLocation", at(x, y)));
		Client client = standIn(Client.class, Map.of("getTopLevelWorldView", house, "getLocalPlayer", player));
		SceneFinder sceneFinder = Guice.createInjector(binder -> binder.bind(Client.class).toInstance(client)).getInstance(SceneFinder.class);
		return sceneFinder.walkTo(standIn(GameObject.class, Map.of("getSceneMinLocation", new Point(20, 10), "getSceneMaxLocation", new Point(20, 11),
			"getLocalLocation", LocalPoint.fromScene(20, 10, house), "getPlane", 0)));
	}

	private static WorldPoint at(int x, int y)
	{
		return BASE.dx(x).dy(y);
	}

	private static <T> T standIn(Class<T> type, Map<String, Object> answers)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, arguments) -> answers.get(method.getName())));
	}
}
