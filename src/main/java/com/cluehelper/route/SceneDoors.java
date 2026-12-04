package com.cluehelper.route;

import com.cluehelper.*;
import java.util.*;
import java.util.regex.Pattern;
import javax.inject.*;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.*;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.client.util.Text;

/**
 * The walk table, like Shortest Path, takes doors as open: a closed one costs a click, not a detour. A locked door
 * stays shut: one with a lock option, or one the game answered with a "locked" message this session.
 */
@Singleton
public final class SceneDoors
{
	private static final String OPEN = "Open";
	/** A web across a way is slashed through like a door is opened. */
	private static final String SLASH = "Slash";
	/** A fence or railing squeezed through (King Lathas' camp) is passed like an opened door. */
	private static final String SQUEEZE = "Squeeze-through";
	/** A doorway walked through (the Lighthouse's) is passed like an opened door. */
	private static final String WALK_THROUGH = "Walk-through";
	private static final Set<String> LOCK_OPTIONS = Set.of("Pick-lock", "Unlock");
	/** A whole word: "You have unlocked a new music track" is no refusal. */
	private static final Pattern LOCKED = Pattern.compile("\\blocked\\b",Pattern.CASE_INSENSITIVE);
	/** WallObject.getOrientationA's sides of its tile. */
	public static final int WEST = 1;
	public static final int NORTH = 2;
	public static final int EAST = 4;
	public static final int SOUTH = 8;
	private static final int OBJECT_TYPE_MASK = 0x1F;
	/** A wall across a tile's diagonal (the Wizards' Tower door) is a game object blocking the whole tile. */
	private static final int DIAGONAL_WALL = 9;
	private static final int ALL_SIDES = CollisionDataFlag.BLOCK_MOVEMENT_WEST | CollisionDataFlag.BLOCK_MOVEMENT_NORTH
		| CollisionDataFlag.BLOCK_MOVEMENT_EAST | CollisionDataFlag.BLOCK_MOVEMENT_SOUTH;

	/** The Barrows tunnels' locked doors, in the form their door varbit gives them: a strange old lockpick opens one. */
	private static final Set<Integer> BARROWS_LOCKED = Set.of(ObjectID.BARROWS_DOOR_LOCKED_R, ObjectID.BARROWS_DOOR_LOCKED_L);
	private static final Set<Integer> LOCKPICKS = Set.of(ItemID.STRANGE_OLD_LOCKPICK, ItemID.STRANGE_OLD_LOCKPICK_FULL);
	/** The use-up fee of a lockpick charge, in tiles of running (half-ticks). */
	private static final int LOCKPICK_FEE = Tables.rows("lockpick use-up fee").get(0).id(0);

	private static final String NONE = "";
	/** The option that opens each object: Open, Slash, Squeeze-through, Walk-through, or NONE. */
	final Map<Integer, String> openOptions = new HashMap<>();
	/** By place: doors share ids across the game, and one locked door doesn't lock every other one like it. */
	final Set<Door> locked = new HashSet<>();
	Door lastOpened;
	/** From each new snapshot's walk gates: a web opens only to a player carrying or wielding something that slashes. */
	@Setter
	volatile boolean canSlash;
	/** What picking a locked door costs a walk on top of opening it: the lockpick's fee unless Save consumables is off. */
	volatile int lockedDoorTiles = LOCKPICK_FEE;
	/** From each new snapshot: the strange old lockpick carried, or -1. */
	volatile int carriedLockpick = -1;
	@Inject
	Client client;

	public void setCarried(Set<Integer> carriedIds)
	{
		carriedLockpick = carriedIds.stream().filter(LOCKPICKS::contains).findFirst().orElse(-1);
	}

	public void setSaveConsumables(SaveConsumables save)
	{
		lockedDoorTiles = save == SaveConsumables.OFF ? 0 : LOCKPICK_FEE;
	}

	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		WorldView view = client.getTopLevelWorldView();
		boolean open = OPEN.equals(Text.removeTags(event.getMenuOption())) && view != null;
		lastOpened = open ? new Door(event.getId(), WorldPoint.fromScene(view, event.getParam0(), event.getParam1(), view.getPlane())) : null;
	}

	public void onChatMessage(ChatMessage message)
	{
		boolean game = message.getType() == ChatMessageType.GAMEMESSAGE || message.getType() == ChatMessageType.SPAM;
		if (game && lastOpened != null && saysLocked(message.getMessage()))
		{
			locked.add(lastOpened);
		}
	}

	static boolean saysLocked(String line)
	{
		return LOCKED.matcher(line).find();
	}

	/** A door locked to one account may open to the next, or to the same one once it has the key. */
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGIN_SCREEN)
		{
			locked.clear();
		}
	}

	/**
	 * Client thread only. A copy of {@code scene}, a capture of {@code view}, with the walls of closed doors cleared and
	 * the sides they open through recorded. A door that {@code table} crosses by a row (one that shuts behind the
	 * player, its opening animated) stays shut, so its row's time counts.
	 */
	public LoadedScene withDoorsOpen(WorldView view, LoadedScene scene, WalkTable table)
	{
		if (scene == null)
		{
			return null;
		}
		Tile[][][] tiles = view.getScene().getTiles();
		int[][][] flags = LoadedScene.copy(scene.getFlags());
		int[][][] doorSides = new int[flags.length][][];
		for (int plane = 0; plane < Math.min(tiles.length, flags.length); plane++)
		{
			if (flags[plane] == null)
			{
				continue;
			}
			doorSides[plane] = new int[flags[plane].length][flags[plane][0].length];
			for (int x = 0; x < tiles[plane].length; x++)
			{
				for (int y = 0; y < tiles[plane][x].length; y++)
				{
					Tile tile = tiles[plane][x][y];
					WallObject wall = tile == null ? null : tile.getWallObject();
					if (wall != null && opensOnClick(wall) && !passedByRow(table, wall.getId(), view, x, y, plane))
					{
						clearWall(flags[plane], doorSides[plane], x, y, wall.getOrientationA());
						doorSides[plane][x][y] |= lockpickFor(wall.getId()) != -1 ? LoadedScene.LOCKED_DOOR : 0;
					}
					if (diagonalDoor(tile) != null)
					{
						clear(flags[plane], x, y, CollisionDataFlag.BLOCK_MOVEMENT_OBJECT);
						doorSides[plane][x][y] |= ALL_SIDES;
					}
				}
			}
		}
		return new LoadedScene(scene.getBaseX(), scene.getBaseY(), scene.getSizeX(), scene.getSizeY(), flags, doorSides, lockedDoorTiles);
	}

	/** Client thread only. A door, web, fence or doorway the path can go through with one click. */
	public boolean opensOnClick(WallObject wall)
	{
		return opensHere(wall);
	}

	private boolean opensHere(TileObject object)
	{
		return opens(object.getId()) && !locked.contains(new Door(object.getId(), object.getWorldLocation()));
	}

	/** Client thread only. The carried lockpick a locked Barrows door is opened with, used on it; -1 for any other object. */
	public int lockpickFor(int objectId)
	{
		return BARROWS_LOCKED.contains(currentForm(objectId)) ? carriedLockpick : -1;
	}

	/** Client thread only. The closed door standing across {@code tile}'s diagonal, or null. */
	public GameObject diagonalDoor(Tile tile)
	{
		if (tile == null)
		{
			return null;
		}
		for (GameObject object : tile.getGameObjects())
		{
			if (object != null && (object.getConfig() & OBJECT_TYPE_MASK) == DIAGONAL_WALL && opensHere(object))
			{
				return object;
			}
		}
		return null;
	}

	/**
	 * Client thread only. A door or web the player opens and walks on from where they stand; not one that carries them
	 * through (squeezed through, or a row's door that shuts behind them).
	 */
	public boolean opensInPlace(WalkTable table, TileObject door)
	{
		String option = openOption(door.getId());
		boolean opened = OPEN.equals(option) || SLASH.equals(option);
		return opened && (table == null || !table.isRowObjectAt(door.getId(), door.getWorldLocation()));
	}

	private static boolean passedByRow(WalkTable table, int id, WorldView view, int sceneX, int sceneY, int plane)
	{
		return table != null && table.isRowObjectAt(id, new WorldPoint(view.getBaseX() + sceneX, view.getBaseY() + sceneY, plane));
	}

	private boolean opens(int id)
	{
		if (BARROWS_LOCKED.contains(currentForm(id)))
		{
			return carriedLockpick != -1;
		}
		String option = openOption(id);
		return isOpening(option) && (canSlash || !SLASH.equals(option));
	}

	/** The object as the player's varbits show it now: a Barrows door is unlocked, locked or no door at all per run. */
	private int currentForm(int id)
	{
		ObjectComposition object = client.getObjectDefinition(id);
		ObjectComposition form = object == null || object.getImpostorIds() == null ? object : object.getImpostor();
		return form == null ? id : form.getId();
	}

	private static boolean isOpening(String action)
	{
		return OPEN.equals(action) || SLASH.equals(action) || SQUEEZE.equalsIgnoreCase(action) || WALK_THROUGH.equalsIgnoreCase(action);
	}

	/** Client thread only. The option that opens a door, web, fence to squeeze through or doorway, or "" for anything else. */
	public String openOption(int id)
	{
		return openOptions.computeIfAbsent(currentForm(id), key ->
		{
			ObjectComposition object = client.getObjectDefinition(key);
			String option = NONE;
			for (String action : object == null || object.getActions() == null ? new String[0] : object.getActions())
			{
				if (action != null && LOCK_OPTIONS.contains(action))
				{
					return NONE;
				}
				option = isOpening(action) ? action : option;
			}
			return option;
		});
	}

	private static void clearWall(int[][] flags, int[][] doorSides, int x, int y, int orientation)
	{
		if ((orientation & WEST) != 0)
		{
			open(flags, doorSides, x, y, CollisionDataFlag.BLOCK_MOVEMENT_WEST);
			open(flags, doorSides, x - 1, y, CollisionDataFlag.BLOCK_MOVEMENT_EAST);
		}
		if ((orientation & NORTH) != 0)
		{
			open(flags, doorSides, x, y, CollisionDataFlag.BLOCK_MOVEMENT_NORTH);
			open(flags, doorSides, x, y + 1, CollisionDataFlag.BLOCK_MOVEMENT_SOUTH);
		}
		if ((orientation & EAST) != 0)
		{
			open(flags, doorSides, x, y, CollisionDataFlag.BLOCK_MOVEMENT_EAST);
			open(flags, doorSides, x + 1, y, CollisionDataFlag.BLOCK_MOVEMENT_WEST);
		}
		if ((orientation & SOUTH) != 0)
		{
			open(flags, doorSides, x, y, CollisionDataFlag.BLOCK_MOVEMENT_SOUTH);
			open(flags, doorSides, x, y - 1, CollisionDataFlag.BLOCK_MOVEMENT_NORTH);
		}
	}

	private static void open(int[][] flags, int[][] doorSides, int x, int y, int side)
	{
		clear(flags, x, y, side);
		if (x >= 0 && x < doorSides.length && y >= 0 && y < doorSides[x].length)
		{
			doorSides[x][y] |= side;
		}
	}

	private static void clear(int[][] flags, int x, int y, int flag)
	{
		if (x >= 0 && x < flags.length && y >= 0 && y < flags[x].length)
		{
			flags[x][y] &= ~flag;
		}
	}

	@Value
	private static class Door
	{
		int id;
		WorldPoint at;
	}
}
