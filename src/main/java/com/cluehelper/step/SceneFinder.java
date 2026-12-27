package com.cluehelper.step;

import com.cluehelper.model.Target;
import java.util.*;
import java.util.stream.*;
import javax.inject.*;
import lombok.Value;
import net.runelite.api.*;
import net.runelite.api.coords.*;

/**
 * Looks in the loaded scene for what a target names: of several alike the one nearest to the player, and in a fight the
 * one fought. Empty for a target that names none, or none that shows now.
 */
@Singleton
public class SceneFinder
{
	@Inject
	Client client;

	public Optional<NPC> npcOf(Target target)
	{
		return target.getNpcs() == null ? Optional.empty() : client.getTopLevelWorldView().npcs().stream()
			.filter(npc -> target.getNpcs().contains(npc.getId()) && npc.getTransformedComposition() != null)
			.min(inOrderOfTheFight(client.getLocalPlayer()))
			.map(NPC.class::cast);
	}

	public Optional<TileObject> objectOf(Target target)
	{
		return target.getObjects() == null ? Optional.empty() : tilesToLookOn(target)
			.flatMap(SceneFinder::objectsOn)
			.filter(object -> target.getObjects().contains(object.getId()) && shownNow(object) != null)
			.min(Comparator.comparing((TileObject object) -> !offers(object, target.getOption())).thenComparingInt(this::distanceTo));
	}

	/** Of a row of lamps or patches with one id each has its own state. */
	private boolean offers(TileObject object, String option)
	{
		return Arrays.asList(shownNow(object).getActions()).contains(option);
	}

	/** Another player's item may lie in view, and the game lets nobody else take it. */
	public Optional<ItemOnTheGround> itemOf(Target target)
	{
		return target.getGroundItems() == null ? Optional.empty() : tilesToLookOn(target)
			.flatMap(tile -> Stream.ofNullable(tile.getGroundItems()).flatMap(List::stream)
				.filter(item -> target.getGroundItems().contains(item.getId()) && item.getOwnership() != TileItem.OWNERSHIP_OTHER)
				.map(item -> new ItemOnTheGround(tile.getItemLayer(), item)))
			.min(Comparator.comparingInt(lying -> distanceTo(lying.getPile())));
	}

	private int distanceTo(TileObject object)
	{
		return object.getLocalLocation().distanceTo(client.getLocalPlayer().getLocalLocation());
	}

	/** First one that is on the player, of several the one the player is on, and then the nearest. */
	private static Comparator<NPC> inOrderOfTheFight(Player player)
	{
		return Comparator.<NPC, Boolean>comparing(npc -> npc.getInteracting() != player)
			.thenComparing(npc -> player.getInteracting() != npc)
			.thenComparingInt(npc -> npc.getLocalLocation().distanceTo(player.getLocalLocation()));
	}

	/** Its own tile, and for a thing with no fixed place every tile of the floor the player is on. */
	private Stream<Tile> tilesToLookOn(Target target)
	{
		WorldView world = client.getTopLevelWorldView();
		Tile[][] floor = world.getScene().getTiles()[world.getPlane()];
		WorldPoint at = target.getAt();
		if (at == null)
		{
			return Stream.of(floor).flatMap(Stream::of).filter(Objects::nonNull);
		}
		LocalPoint tile = at.getPlane() == world.getPlane() ? LocalPoint.fromWorld(world, at) : null;
		return tile == null ? Stream.empty() : Stream.ofNullable(floor[tile.getSceneX()][tile.getSceneY()]);
	}

	private static Stream<TileObject> objectsOn(Tile tile)
	{
		return Stream.concat(Stream.of(tile.getGameObjects()),
				Stream.of(tile.getWallObject(), tile.getDecorativeObject(), tile.getGroundObject()))
			.filter(Objects::nonNull);
	}

	/** The form a var gives an object now. Null where it is not there at all. */
	public ObjectComposition shownNow(TileObject object)
	{
		ObjectComposition composition = client.getObjectDefinition(object.getId());
		return composition.getImpostorIds() == null ? composition : composition.getImpostor();
	}

	@Value
	public static class ItemOnTheGround
	{
		ItemLayer pile;
		TileItem item;
	}
}
