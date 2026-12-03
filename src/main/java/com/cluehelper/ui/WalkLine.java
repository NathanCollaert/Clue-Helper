package com.cluehelper.ui;

import com.cluehelper.BackgroundThread;
import com.cluehelper.route.*;
import java.util.List;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.coords.*;
import net.runelite.client.callback.ClientThread;

/**
 * The walk the path line draws, searched off the client thread, on its own runner so it never supersedes a route plan:
 * once per goal, and again once the player leaves it. Client thread.
 */
@Singleton
final class WalkLine
{
	/** A player this far from every tile of the walk still ahead took another way, or went back over an obstacle. */
	private static final int OFF_WALK_TILES = 2;
	/** A player this far from all of it landed elsewhere (a teleport, a lever): the walk no longer leads from them. */
	private static final int LANDED_AWAY_TILES = 10;

	@Inject
	Client client;
	@Inject
	RoutePlanner routes;
	@Inject
	WorldWalk walker;
	PlannerRunner runner;

	WalkGoal goal;
	WalkCosts here;
	List<WorldPoint> walk = List.of();
	/** The index of the walk's tile the player last stood nearest. */
	int passed;
	boolean stale;
	WorldPoint searchedFrom;

	@Inject
	void init(BackgroundThread executor, ClientThread clientThread)
	{
		runner = new PlannerRunner(executor, clientThread);
	}

	/**
	 * Searches the walk to {@code goal} again when it is new, left, or stale; the walk found last stays until then, unless
	 * the player is away from it.
	 */
	void follow(WorldView view, WalkCosts here, WalkGoal goal)
	{
		boolean newGoal = !goal.equals(this.goal);
		boolean again = stale || isLeft() || isStandingOff() || here != this.here && (walk.isEmpty() || !isInSearchedScene());
		if (newGoal || again && !runner.isWorking())
		{
			search(view, here, goal);
		}
	}

	/** The walk found last, from where the player stood then; it stands while the next search runs (a wandering NPC). */
	List<WorldPoint> getWalk()
	{
		return walk;
	}

	/**
	 * Moves on along the walk to its tile nearest the player, never back. Of tiles as near, the later one wins (past a
	 * door, the tile before it can be as near through the wall, and the door would count as ahead again), unless the
	 * player can't step to it yet.
	 */
	void advance()
	{
		Player local = client.getLocalPlayer();
		if (local == null)
		{
			return;
		}
		WorldPoint at = local.getWorldLocation();
		int nearestDistance = Integer.MAX_VALUE;
		for (int i = passed; i < walk.size(); i++)
		{
			WorldPoint tile = walk.get(i);
			int distance = tile.getPlane() == at.getPlane() ? tile.distanceTo2D(at) : Integer.MAX_VALUE;
			boolean neighbourTie = distance == nearestDistance && distance == 1;
			if (distance < nearestDistance || distance == nearestDistance && !(neighbourTie && isClosedOff(client.getTopLevelWorldView(), at, tile)))
			{
				passed = i;
				nearestDistance = distance;
			}
		}
	}

	/**
	 * A neighbour the game won't step to now. The line is laid with doors open, so it can cross a doorway diagonally and
	 * miss the tile in front of the door: standing there, the tile behind a door not yet opened is as near as the one
	 * before it, but not passed.
	 */
	private static boolean isClosedOff(WorldView view, WorldPoint at, WorldPoint tile)
	{
		return !view.isInstance() && view.contains(at) && view.contains(tile)
			&& !new WorldArea(at, 1, 1).canTravelInDirection(view, tile.getX() - at.getX(), tile.getY() - at.getY());
	}

	/** The walk from the player on: from the tile {@link #advance} reached. */
	List<WorldPoint> getAhead()
	{
		return walk.subList(Math.min(passed, walk.size()), walk.size());
	}

	/** After a gate, cart or shortcut the player may have gone back the way they came. */
	void forget()
	{
		stale = true;
	}

	/**
	 * A goal searched again from a tile no walk leaves (a stepping stone mid-shortcut) finds nothing: the walk found
	 * before stands. A new goal out of reach still clears it, never leading the wrong way, and so does a landing away from
	 * it while the search runs.
	 */
	private void search(WorldView view, WalkCosts here, WalkGoal goal)
	{
		boolean sameGoal = goal.equals(this.goal);
		this.goal = goal;
		this.here = here;
		stale = false;
		Player local = client.getLocalPlayer();
		WalkData data = routes.getWalk();
		if (local == null || data == null)
		{
			return;
		}
		Ground ground = view.isInstance() ? Ground.sceneOnly(here.getScene())
			: Ground.world(data.getMap(), here.getScene(), data.getTable(), routes.openRows());
		WorldPoint from = local.getWorldLocation();
		searchedFrom = from;
		if (isAwayFrom(LANDED_AWAY_TILES))
		{
			walk = List.of();
			passed = 0;
		}
		runner.submit(() -> walker.path(ground, from, goal), found ->
		{
			if (found.isEmpty() && sameGoal)
			{
				return;
			}
			walk = found;
			passed = 0;
		});
	}

	/**
	 * Right after a teleport the walk is searched from the landing with the scene left behind: the world map stands in
	 * for the landing's surroundings and can miss a way the scene has (past Mount Karuulm's elevator), so the walk is
	 * searched again once a scene around the player comes.
	 */
	private boolean isInSearchedScene()
	{
		Player local = client.getLocalPlayer();
		LoadedScene scene = here == null ? null : here.getScene();
		return local == null || scene != null && scene.contains(local.getWorldLocation());
	}

	/**
	 * Stopped beside the walk rather than on it: the line starts at the player again. Only once stopped, as a walk's own
	 * steps often cut a corner the other way.
	 */
	private boolean isStandingOff()
	{
		Player local = client.getLocalPlayer();
		if (local == null || walk.isEmpty() || local.getPoseAnimation() != local.getIdlePoseAnimation())
		{
			return false;
		}
		WorldPoint at = local.getWorldLocation();
		return !at.equals(searchedFrom) && !getAhead().contains(at);
	}

	private boolean isLeft()
	{
		return isAwayFrom(OFF_WALK_TILES);
	}

	private boolean isAwayFrom(int tiles)
	{
		Player local = client.getLocalPlayer();
		if (local == null || walk.isEmpty())
		{
			return false;
		}
		WorldPoint at = local.getWorldLocation();
		return getAhead().stream().noneMatch(tile -> tile.getPlane() == at.getPlane() && tile.distanceTo2D(at) <= tiles);
	}
}
