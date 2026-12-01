package com.cluehelper;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.NPC;
import net.runelite.api.ObjectComposition;
import net.runelite.api.Tile;
import net.runelite.api.TileObject;
import net.runelite.api.WallObject;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.client.RuneLite;
import net.runelite.client.eventbus.Subscribe;

/**
 * Answers the questions about the world that data can't: walk near a door and {@link #DOORS} lists every door-like
 * object around the player (id, name, options, tile, wall edge) once; stay near a wandering NPC and {@link #NPC_BOXES} keeps the
 * box it has been seen in. Which message a locked door gives is in the timeline.
 */
@Slf4j
final class WorldProbe
{
	static final File DIR = new File(RuneLite.RUNELITE_DIR, "clue-helper/probes");
	static final File DOORS = new File(DIR, "doors.tsv");
	static final File NPC_BOXES = new File(DIR, "npc-boxes.tsv");
	private static final int SCAN_RADIUS = 10;
	private static final Set<String> WATCHED_NPCS = Set.of("Gnome Coach");
	private static final Set<String> DOOR_OPTIONS = Set.of("Open", "Close", "Pick-lock", "Unlock", "Enter", "Pay-toll(2-Ecto)",
		"Squeeze-through", "Walk-through", "Climb-over", "Push", "Search", "Move", "Crawl-through", "Slash");

	private final Client client;
	private final Set<String> seenObjects = new HashSet<>();
	private final Map<String, int[]> npcBoxes = new HashMap<>();

	WorldProbe(Client client)
	{
		this.client = client;
	}

	@Subscribe
	public void onGameTick(GameTick tick)
	{
		scanDoors();
		watchNpcs();
	}

	private void scanDoors()
	{
		WorldView view = client.getTopLevelWorldView();
		if (view == null || client.getLocalPlayer() == null || client.getLocalPlayer().getLocalLocation() == null)
		{
			return;
		}
		LocalPoint here = client.getLocalPlayer().getLocalLocation();
		Tile[][] plane = view.getScene().getTiles()[view.getPlane()];
		for (int x = Math.max(0, here.getSceneX() - SCAN_RADIUS); x <= Math.min(plane.length - 1, here.getSceneX() + SCAN_RADIUS); x++)
		{
			for (int y = Math.max(0, here.getSceneY() - SCAN_RADIUS); y <= Math.min(plane[x].length - 1, here.getSceneY() + SCAN_RADIUS); y++)
			{
				Tile tile = plane[x][y];
				if (tile == null)
				{
					continue;
				}
				note(tile.getWallObject());
				for (GameObject object : tile.getGameObjects())
				{
					note(object);
				}
			}
		}
	}

	private void note(TileObject object)
	{
		if (object == null)
		{
			return;
		}
		ObjectComposition shown = client.getObjectDefinition(object.getId());
		if (shown.getImpostorIds() != null && shown.getImpostor() != null)
		{
			shown = shown.getImpostor();
		}
		List<String> options = Arrays.stream(shown.getActions()).filter(Objects::nonNull).collect(Collectors.toList());
		if (options.stream().noneMatch(DOOR_OPTIONS::contains))
		{
			return;
		}
		WorldPoint at = object.getWorldLocation();
		String line = object.getId() + "\t" + shown.getName() + "\t" + String.join("/", options) + "\t"
			+ at.getX() + " " + at.getY() + " " + at.getPlane() + "	" + orientation(object);
		if (seenObjects.add(line))
		{
			append(DOORS, line);
		}
	}

	/** A wall's edge: 1 west, 2 north, 4 east, 8 south of its tile (two of them for a corner); a game object's turn. */
	private static int orientation(TileObject object)
	{
		return object instanceof WallObject ? ((WallObject) object).getOrientationA()
			: object instanceof GameObject ? ((GameObject) object).getOrientation() : -1;
	}

	private void watchNpcs()
	{
		for (NPC npc : client.getNpcs())
		{
			if (npc.getName() == null || !WATCHED_NPCS.contains(npc.getName()))
			{
				continue;
			}
			WorldPoint at = npc.getWorldLocation();
			int[] box = npcBoxes.computeIfAbsent(npc.getName() + "\t" + at.getPlane(), k -> new int[] {at.getX(), at.getY(), at.getX(), at.getY(), 0});
			boolean grew = at.getX() < box[0] || at.getY() < box[1] || at.getX() > box[2] || at.getY() > box[3];
			box[0] = Math.min(box[0], at.getX());
			box[1] = Math.min(box[1], at.getY());
			box[2] = Math.max(box[2], at.getX());
			box[3] = Math.max(box[3], at.getY());
			box[4]++;
			if (grew)
			{
				append(NPC_BOXES, npc.getName() + "\tplane " + at.getPlane() + "\tbox " + box[0] + " " + box[1] + " " + box[2] + " " + box[3]
					+ "\tseen " + box[4] + " ticks");
			}
		}
	}

	private static void append(File file, String line)
	{
		try
		{
			Files.createDirectories(DIR.toPath());
			Files.write(file.toPath(), List.of(line), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			log.warn("could not write {}", file.getAbsolutePath(), e);
		}
	}
}
