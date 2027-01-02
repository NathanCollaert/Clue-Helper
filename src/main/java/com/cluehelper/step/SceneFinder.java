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
	/** North, east, south and west first, so that a walk turns no more than it has to. */
	private static final int[][] DIRECTIONS = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}, {1, 1}, {1, -1}, {-1, -1}, {-1, 1}};

	private static final String OPEN = "Open";
	/** What a door, a doorway, a tent's flap or a gap in a fence or a wall is clicked with to get through it. */
	private static final List<String> THROUGH_A_DOOR = List.of(OPEN, "Walk-through", "Go-through", "Pass-through", "Enter",
		"Squeeze-through", "Crawl-under");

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

	/** As a closed trapdoor, which has the option looked for only once it is open. */
	public boolean isToBeOpenedFirst(TileObject object, List<String> words)
	{
		return offers(object, OPEN) && words.stream().noneMatch(word -> offers(object, word));
	}

	/** The map has every door open; the scene has the step through a shut one blocked. */
	public Stream<TileObject> shutDoorsOn(List<WorldPoint> way)
	{
		return IntStream.range(1, way.size())
			.filter(next -> isBlocked(way.get(next - 1), way.get(next)))
			.boxed()
			.flatMap(next -> objectsBetween(way.get(next - 1), way.get(next)))
			.filter(object -> shownNow(object) != null && wayThrough(object).isPresent())
			.distinct();
	}

	/** Its option to get through it. Empty for what is no door. */
	public Optional<String> wayThrough(TileObject door)
	{
		return THROUGH_A_DOOR.stream().filter(word -> offers(door, word)).findFirst();
	}

	/** Not for tiles out of the scene, and not between the two ends of stairs. */
	private boolean isBlocked(WorldPoint from, WorldPoint to)
	{
		return from.distanceTo(to) == 1 && isInTheScene(from) && isInTheScene(to) && oneStepFrom(from).noneMatch(to::equals);
	}

	private boolean isInTheScene(WorldPoint tile)
	{
		return WorldPoint.isInScene(client.getTopLevelWorldView(), tile.getX(), tile.getY());
	}

	/** On both tiles, and for a slantwise step on the two beside it as well. */
	private Stream<TileObject> objectsBetween(WorldPoint from, WorldPoint to)
	{
		return Stream.of(from, to, new WorldPoint(from.getX(), to.getY(), from.getPlane()), new WorldPoint(to.getX(), from.getY(), from.getPlane()))
			.flatMap(tile -> tilesToLookOn(Target.builder().at(tile).build()))
			.flatMap(SceneFinder::objectsOn);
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

	/**
	 * The steps from these tiles to every tile of their floor a player can walk to, one step at a time where the scene's
	 * collision lets them: walls count, and a closed door blocks.
	 */
	public Map<WorldPoint, Integer> stepsFrom(List<WorldPoint> tiles)
	{
		Map<WorldPoint, Integer> steps = new HashMap<>();
		Queue<WorldPoint> toStepFrom = new ArrayDeque<>(tiles);
		toStepFrom.forEach(tile -> steps.put(tile, 0));
		while (!toStepFrom.isEmpty())
		{
			WorldPoint tile = toStepFrom.poll();
			oneStepFrom(tile).filter(next -> !steps.containsKey(next)).forEach(next ->
			{
				steps.put(next, steps.get(tile) + 1);
				toStepFrom.add(next);
			});
		}
		return steps;
	}

	private Stream<WorldPoint> oneStepFrom(WorldPoint tile)
	{
		return Stream.of(DIRECTIONS)
			// From a tile at the edge, asking for a step out of the scene throws.
			.filter(way -> isInTheScene(tile.dx(way[0]).dy(way[1]))
				&& new WorldArea(tile, 1, 1).canTravelInDirection(client.getTopLevelWorldView(), way[0], way[1]))
			.map(way -> tile.dx(way[0]).dy(way[1]));
	}

	/** The tiles from the player's to one straight beside the object, by the scene alone. Empty where no walk leads there. */
	public List<WorldPoint> walkTo(TileObject object)
	{
		List<WorldPoint> under = tilesUnder(object);
		WorldPoint player = client.getLocalPlayer().getWorldLocation();
		if (under.contains(player))
		{
			return List.of(player);
		}
		Map<WorldPoint, Integer> stepsToIt = stepsFrom(under.stream()
			.flatMap(tile -> oneStepFrom(tile).filter(beside -> beside.getX() == tile.getX() || beside.getY() == tile.getY()))
			.collect(Collectors.toList()));
		return stepsToIt.containsKey(player)
			? Stream.iterate(player, Objects::nonNull, tile -> stepCloser(tile, stepsToIt)).collect(Collectors.toList())
			: List.of();
	}

	/** Null for a tile the steps lead to. */
	private WorldPoint stepCloser(WorldPoint tile, Map<WorldPoint, Integer> stepsToIt)
	{
		int oneLess = stepsToIt.get(tile) - 1;
		return oneStepFrom(tile).filter(next -> Objects.equals(stepsToIt.get(next), oneLess)).findFirst().orElse(null);
	}

	private List<WorldPoint> tilesUnder(TileObject object)
	{
		LocalPoint middle = object.getLocalLocation();
		Point tile = new Point(middle.getSceneX(), middle.getSceneY());
		Point first = object instanceof GameObject ? ((GameObject) object).getSceneMinLocation() : tile;
		Point last = object instanceof GameObject ? ((GameObject) object).getSceneMaxLocation() : tile;
		return IntStream.rangeClosed(first.getX(), last.getX()).boxed()
			.flatMap(x -> IntStream.rangeClosed(first.getY(), last.getY())
				.mapToObj(y -> WorldPoint.fromScene(client.getTopLevelWorldView(), x, y, object.getPlane())))
			.collect(Collectors.toList());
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
