package com.cluehelper.guide;

import com.cluehelper.step.SubStep;
import com.cluehelper.transport.Category;
import java.util.*;
import javax.inject.*;
import lombok.Getter;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.AnimationID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarbitID;

/**
 * Client thread. An obelisk takes Set Destination and its list line, then Teleport to Destination, then a wait on the
 * platform. The game keeps one destination for every obelisk in a varbit, sent from login.
 */
@Singleton
final class ObeliskDestination
{
	private static final String SET = "Set Destination";
	private static final String TELEPORT = "Teleport to Destination";
	/**
	 * Each value of the destination varbit, from 1, names a destination rather than its line in the list. It reads 0
	 * for a moment at login and on a hop, before the game sends it, which matches no destination.
	 */
	private static final List<String> DESTINATIONS = List.of(
		"Level 44 Wilderness", "Level 27 Wilderness", "Level 35 Wilderness",
		"Level 13 Wilderness", "Level 19 Wilderness", "Level 50 Wilderness");
	/** The jump follows the portal animation within a tick or two. */
	private static final int LANDING_TICKS = 4;
	/** An obelisk row's origin is its platform's south-west tile; the pillars stand a tile out from the platform's corners. */
	private static final int PILLAR_TILES = 4;
	private static final Set<Integer> LIT_PILLAR = Set.of(ObjectID.WILDERNESS_PORTAL_STONE_GLOWING);

	@Inject
	Client client;
	@Inject
	SceneObjects sceneObjects;
	int destination;
	boolean changed;
	/** The step's obelisk is activated: Teleport to Destination clicked from afar only walks there, so its pillars tell. */
	@Getter
	boolean lit;
	int litTick = ActWatcher.NEVER;
	int portalTick = ActWatcher.NEVER;

	/** The list line a Set Destination target picks; null for any other target. */
	static String listLine(MenuTarget target)
	{
		List<String> path = target.getPath();
		return path.size() == 2 && SET.equals(path.get(0)) ? path.get(1) : null;
	}

	/**
	 * Teleport to Destination once the obelisks already lead where the target's list line would set them, and nothing
	 * once the obelisk is lit: only the platform is left.
	 */
	MenuTarget nextClick(MenuTarget target)
	{
		if (lit)
		{
			return MenuTarget.NONE;
		}
		String line = listLine(target);
		boolean set = line != null && destination > 0 && destination <= DESTINATIONS.size()
			&& line.endsWith(DESTINATIONS.get(destination - 1));
		return set ? target.toBuilder().path(List.of(TELEPORT)).build() : target;
	}

	/** @return whether the destination changed, or the obelisk lit up or went out */
	boolean takeChanged()
	{
		boolean was = changed;
		changed = false;
		return was;
	}

	/** Call every tick, before anything can end the tick early: the portal animation lasts only a tick or two. */
	void onGameTick(SubStep current)
	{
		int nowDestination = client.getVarbitValue(VarbitID.WILDERNESS_PORTAL_CHOICE);
		changed |= nowDestination != destination;
		destination = nowDestination;
		boolean obeliskStep = current != null && current.getRow() != null && current.getRow().getCategory() == Category.WILDERNESS_OBELISK;
		watchPortal(obeliskStep);
		if (obeliskStep && isLitAround(current.getWaypoint()))
		{
			litTick = client.getTickCount();
		}
		// The pillars go out a tick before the portal opens, and stay out until the landing
		boolean litLately = litTick != ActWatcher.NEVER && client.getTickCount() - litTick <= LANDING_TICKS;
		boolean nowLit = obeliskStep && (portalTick != ActWatcher.NEVER || litLately);
		changed |= nowLit != lit;
		lit = nowLit;
	}

	/** The portal opening on the obelisk step, until the landing is due. */
	private void watchPortal(boolean onObeliskStep)
	{
		Player local = client.getLocalPlayer();
		if (onObeliskStep && portalTick == ActWatcher.NEVER && local != null && local.getAnimation() == AnimationID.HUMAN_WILDERNESS_PORTAL)
		{
			portalTick = client.getTickCount();
		}
		if (portalTick != ActWatcher.NEVER && client.getTickCount() - portalTick > LANDING_TICKS)
		{
			portalTick = ActWatcher.NEVER;
		}
	}

	private boolean isLitAround(WorldPoint platform)
	{
		if (platform == null)
		{
			return false;
		}
		for (int dx = -PILLAR_TILES; dx <= PILLAR_TILES; dx++)
		{
			for (int dy = -PILLAR_TILES; dy <= PILLAR_TILES; dy++)
			{
				if (sceneObjects.on(platform.dx(dx).dy(dy)).stream().anyMatch(pillar -> sceneObjects.isFormOf(pillar.getId(), LIT_PILLAR)))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** The destination stays: the game keeps it. */
	void clear()
	{
		changed = false;
		lit = false;
		litTick = ActWatcher.NEVER;
		portalTick = ActWatcher.NEVER;
	}
}
