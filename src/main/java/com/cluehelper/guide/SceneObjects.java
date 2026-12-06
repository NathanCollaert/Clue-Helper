package com.cluehelper.guide;

import com.cluehelper.route.LoadedScene;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.*;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.coords.*;
import static java.util.stream.Collectors.*;

/** Client thread only. */
@Singleton
public final class SceneObjects
{
	private static final String BANK = "Bank";
	/** Some bank chests open with Use. */
	private static final String USE = "Use";

	@Inject
	Client client;

	List<TileObject> banksNear(WorldPoint at, int radius)
	{
		if (at == null)
		{
			return List.of();
		}
		List<TileObject> found = new ArrayList<>();
		for (Tile tile : tilesOnFloor())
		{
			WorldPoint where = tile.getWorldLocation();
			if (where.getPlane() != at.getPlane() || where.distanceTo2D(at) > radius)
			{
				continue;
			}
			for (GameObject object : tile.getGameObjects())
			{
				if (object != null && !found.contains(object) && banks(client.getObjectDefinition(object.getId())))
				{
					found.add(object);
				}
			}
		}
		return found;
	}

	List<NPC> bankersNear(WorldPoint at, int radius)
	{
		return npcsNear(at, radius, BANK);
	}

	List<NPC> npcsNear(WorldPoint at, int radius, String option)
	{
		return at == null ? List.of() : npcs(npc -> offers(npc, option) && npc.getWorldLocation().distanceTo2D(at) <= radius);
	}

	List<NPC> npcsNamed(Set<String> names)
	{
		return npcs(npc -> isNamed(npc, names));
	}

	/** By the name menus show, both sides normalised: core's "Ali the Kebab seller" is a menu's "ali the kebab seller". */
	public static boolean isNamed(NPC npc, Collection<String> names)
	{
		String name = MenuLabels.normalise(npc.getName());
		return !name.isEmpty() && names.stream().map(MenuLabels::normalise).anyMatch(name::equals);
	}

	List<NPC> npcs(Set<Integer> ids)
	{
		return npcs(npcOf(ids));
	}

	/** One of these NPCs, in any form it shows as. */
	public Predicate<NPC> npcOf(Set<Integer> ids)
	{
		Set<Integer> forms = withNpcForms(ids);
		return npc -> forms.contains(npc.getId())
			|| npc.getTransformedComposition() != null && forms.contains(npc.getTransformedComposition().getId());
	}

	/**
	 * The ids with the NPCs their multi-NPC forms show as: a clue's Viggora (6122) is the Mysterious ghost (3455) that
	 * spawns.
	 */
	private Set<Integer> withNpcForms(Set<Integer> ids)
	{
		Set<Integer> forms = new HashSet<>(ids);
		for (int id : ids)
		{
			NPCComposition npc = client.getNpcDefinition(id);
			int[] configs = npc == null ? null : npc.getConfigs();
			if (configs != null)
			{
				Arrays.stream(configs).filter(form -> form >= 0).forEach(forms::add);
			}
		}
		return forms;
	}

	List<NPC> npcs(Predicate<NPC> wanted)
	{
		WorldView view = client.getTopLevelWorldView();
		return view == null ? List.of() : view.npcs().stream().filter(wanted).collect(toList());
	}

	/** Whether the scene still holds this NPC: one that despawned, or came back into view as a new NPC, is gone. */
	boolean isLoaded(NPC npc)
	{
		WorldView view = client.getTopLevelWorldView();
		return view != null && view.npcs().byIndex(npc.getIndex()) == npc;
	}

	private static boolean offers(NPC npc, String option)
	{
		NPCComposition composition = npc.getTransformedComposition();
		return composition != null && Widgets.hasAction(composition.getActions(), option);
	}

	private static boolean banks(ObjectComposition composition)
	{
		if (composition == null)
		{
			return false;
		}
		ObjectComposition shown = LeftClicks.shownForm(composition);
		boolean bankChest = shown.getName() != null && shown.getName().toLowerCase(Locale.ROOT).startsWith("bank")
			&& Widgets.hasAction(shown.getActions(), USE);
		return Widgets.hasAction(shown.getActions(), BANK) || bankChest;
	}

	/** A house entry lands on one floor and moves up the next tick, so every floor is searched. */
	List<TileObject> find(Set<Integer> ids)
	{
		WorldView view = client.getTopLevelWorldView();
		if (ids.isEmpty() || view == null)
		{
			return List.of();
		}
		List<TileObject> found = new ArrayList<>();
		for (Tile[][] plane : view.getScene().getTiles())
		{
			for (Tile[] row : plane)
			{
				for (Tile tile : row)
				{
					if (tile == null)
					{
						continue;
					}
					for (TileObject object : LoadedScene.objectsOn(tile))
					{
						if (!found.contains(object) && isFormOf(object.getId(), ids))
						{
							found.add(object);
						}
					}
				}
			}
		}
		return found;
	}

	/** The objects on one tile of the loaded scene; none outside it. */
	List<TileObject> on(WorldPoint at)
	{
		Tile tile = LoadedScene.tile(client.getTopLevelWorldView(), at);
		return tile == null ? List.of() : LoadedScene.objectsOn(tile);
	}

	/**
	 * By its own id, or any form it can show: a trapdoor (12266) shows as closed (12267) or open (12268), and stays the
	 * step's while it is open.
	 */
	public boolean isFormOf(int objectId, Set<Integer> ids)
	{
		if (ids.contains(objectId))
		{
			return true;
		}
		int[] forms = client.getObjectDefinition(objectId).getImpostorIds();
		return forms != null && Arrays.stream(forms).anyMatch(ids::contains);
	}

	/** Every loaded tile on the player's floor with that item on the ground. */
	List<WorldPoint> groundItemTiles(int itemId)
	{
		return tilesOnFloor().stream()
			.filter(tile -> tile.getGroundItems() != null && tile.getGroundItems().stream().anyMatch(item -> item.getId() == itemId))
			.map(Tile::getWorldLocation).collect(toUnmodifiableList());
	}

	/** The loaded tiles on the player's floor; none while no scene is loaded. */
	private List<Tile> tilesOnFloor()
	{
		WorldView view = client.getTopLevelWorldView();
		return view == null ? List.of() : loaded(view.getScene().getTiles()[view.getPlane()]).collect(toList());
	}

	private static Stream<Tile> loaded(Tile[][] plane)
	{
		return Arrays.stream(plane).flatMap(Arrays::stream).filter(Objects::nonNull);
	}
}
