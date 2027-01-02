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
		shutTheGap();
		assertEquals(List.of(), walkFrom(18, 11));
	}

	@Test
	public void fromItsCornerTheWalkGoesOnToASideOfIt()
	{
		assertEquals(List.of(at(21, 12), at(21, 11)), walkFrom(21, 12));
	}

	@Test
	public void aDoorOnTheWayIsFoundWhileItIsShut()
	{
		WallObject door = standIn(WallObject.class, Map.of("getId", 1535, "hashCode", 1535, "equals", true));
		Tile[][][] tiles = new Tile[1][SIZE][SIZE];
		tiles[0][20][GAP] = standIn(Tile.class, Map.of("getGameObjects", new GameObject[0], "getWallObject", door));
		SceneFinder sceneFinder = finderFrom(18, GAP, tiles);
		List<WorldPoint> way = List.of(at(18, GAP), at(19, GAP), at(20, GAP), at(21, GAP), at(SIZE, GAP), at(SIZE + 1, GAP));
		List<WorldPoint> besideIt = List.of(at(20, GAP), at(20, GAP + 1));

		assertEquals(List.of(), sceneFinder.shutDoorsOn(way).collect(Collectors.toList()));
		shutTheGap();
		assertEquals(1, sceneFinder.shutDoorsOn(way).filter(found -> found == door).count());
		assertEquals(0, sceneFinder.shutDoorsOn(besideIt).count());
	}

	@Test
	public void aWayMayRunAlongTheEdgeOfTheSceneAndOverIt()
	{
		for (int[] column : flags)
		{
			Arrays.fill(column, 0);
		}
		SceneFinder sceneFinder = finderFrom(18, 11, new Tile[1][SIZE][SIZE]);
		for (int x = -2; x <= SIZE + 1; x++)
		{
			for (int y = -2; y <= SIZE + 1; y++)
			{
				List<WorldPoint> thereAndBackEveryWay = List.of(at(x, y), at(x + 1, y), at(x, y + 1), at(x, y), at(x + 1, y + 1), at(x, y + 1), at(x, y), at(x, y + 1), at(x + 1, y), at(x, y));
				assertEquals(0, sceneFinder.shutDoorsOn(thereAndBackEveryWay).count());
			}
		}
		assertEquals(SIZE * SIZE, sceneFinder.stepsFrom(List.of(at(18, 11))).size());
	}

	private void shutTheGap()
	{
		flags[LAST_WEST_OF_THE_WALL][GAP] |= BLOCK_MOVEMENT_EAST;
		flags[LAST_WEST_OF_THE_WALL + 1][GAP] |= BLOCK_MOVEMENT_WEST;
	}

	private List<WorldPoint> walkFrom(int x, int y)
	{
		return finderFrom(x, y, new Tile[1][SIZE][SIZE]).walkTo(standIn(GameObject.class, Map.of("getSceneMinLocation", new Point(20, 10),
			"getSceneMaxLocation", new Point(20, 11), "getLocalLocation", new LocalPoint(20 << 7, 10 << 7, -1), "getPlane", 0)));
	}

	private SceneFinder finderFrom(int x, int y, Tile[][][] tiles)
	{
		CollisionData collision = standIn(CollisionData.class, Map.of("getFlags", flags));
		WorldView house = standIn(WorldView.class, Map.of("getCollisionMaps", new CollisionData[]{collision}, "getBaseX", BASE.getX(), "getBaseY", BASE.getY(),
			"getSizeX", SIZE, "getSizeY", SIZE, "getPlane", 0, "getId", -1, "getScene", standIn(Scene.class, Map.of("getTiles", tiles))));
		Player player = standIn(Player.class, Map.of("getWorldLocation", at(x, y)));
		Client client = standIn(Client.class, Map.of("getTopLevelWorldView", house, "getLocalPlayer", player,
			"getObjectDefinition", standIn(ObjectComposition.class, Map.of("getActions", new String[]{"Open", null}))));
		return Guice.createInjector(binder -> binder.bind(Client.class).toInstance(client)).getInstance(SceneFinder.class);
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
