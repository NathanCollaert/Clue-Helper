package com.cluehelper.show;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.Guide;
import com.cluehelper.model.Target;
import com.cluehelper.show.PartFinder.Part;
import java.util.*;
import java.util.stream.*;
import javax.inject.*;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.coords.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.eventbus.*;

/**
 * Finds in the scene and the interfaces what the guide has the player click. Once a tick: the frames until the next one
 * use what it found.
 */
@Singleton
public class TargetFinder
{
	private static final float AFTER_THE_GUIDE = -5;

	@Inject
	EventBus eventBus;

	@Inject
	Client client;

	@Inject
	ClueHelperConfig config;

	@Inject
	Guide guide;

	@Inject
	PartFinder partFinder;

	@Getter
	List<Found> found = List.of();

	@Getter
	List<Part> parts = List.of();

	public void start()
	{
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
		forget();
	}

	@Subscribe(priority = AFTER_THE_GUIDE)
	public void onGameTick(GameTick tick)
	{
		Guide.Shown shown = guide.getShown();
		if (shown == null || !config.highlight())
		{
			forget();
			return;
		}
		Guide.Entry now = shown.getNow();
		found = Stream.of(now == null ? null : now.getSubStep().getTarget(), shown.getCrossing())
			.filter(Objects::nonNull)
			.map(this::find)
			.flatMap(Optional::stream)
			.collect(Collectors.toList());
		List<Part> before = parts;
		parts = now == null ? List.of() : partFinder.find(now);
		parts.stream()
			.filter(part -> part.getWidget().getParentId() == InterfaceID.FairyringsLog.CONTENTS && !before.contains(part))
			.forEach(code -> scrollTheLogTo(code.getWidget()));
	}

	/** Only when the code comes to be marked, so that the player can scroll on. */
	private void scrollTheLogTo(Widget code)
	{
		client.runScript(ScriptID.UPDATE_SCROLLBAR, InterfaceID.FairyringsLog.SCROLLBAR, InterfaceID.FairyringsLog.CONTENTS,
			code.getRelativeY());
	}

	private void forget()
	{
		found = List.of();
		parts = List.of();
	}

	/** What was found belongs to the scene that goes. */
	@Subscribe
	public void onGameStateChanged(GameStateChanged change)
	{
		if (change.getGameState() != GameState.LOGGED_IN)
		{
			forget();
		}
	}

	/** Of several alike the one nearest to the player. Empty where none is loaded, and where it does not show now. */
	public Optional<Found> find(Target target)
	{
		LocalPoint player = client.getLocalPlayer().getLocalLocation();
		if (target.getNpcs() != null)
		{
			return client.getTopLevelWorldView().npcs().stream()
				.filter(npc -> target.getNpcs().contains(npc.getId()) && npc.getTransformedComposition() != null)
				.min(Comparator.comparingInt(npc -> npc.getLocalLocation().distanceTo(player)))
				.map(npc -> new Found(npc, null, isFirst(target, npc.getTransformedComposition().getActions())));
		}
		return target.getObjects() == null ? Optional.empty() : tilesToLookOn(target)
			.flatMap(TargetFinder::objectsOn)
			.filter(object -> target.getObjects().contains(object.getId()) && shownNow(object) != null)
			.min(Comparator.comparingInt(object -> object.getLocalLocation().distanceTo(player)))
			.map(object -> new Found(null, object, isFirst(target, shownNow(object).getActions())));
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
	private ObjectComposition shownNow(TileObject object)
	{
		ObjectComposition composition = client.getObjectDefinition(object.getId());
		return composition.getImpostorIds() == null ? composition : composition.getImpostor();
	}

	/** The game's own order: a menu another plugin or a setting changes is not seen here. */
	private static boolean isFirst(Target target, String[] options)
	{
		return target.getItems() == null
			&& Stream.of(options).filter(Objects::nonNull).findFirst().filter(target.getOption()::equals).isPresent();
	}

	/** One of the two is there, the other null. */
	@Value
	public static class Found
	{
		NPC npc;
		TileObject object;
		/** A left click does what the target asks. */
		boolean leftClick;
	}
}
