package com.cluehelper.show;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.Guide;
import com.cluehelper.model.*;
import com.cluehelper.player.ClueInHand;
import com.cluehelper.route.Routes;
import com.cluehelper.show.TargetFinder.Found;
import com.cluehelper.step.SceneFinder;
import com.cluehelper.travel.*;
import com.google.common.collect.Lists;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.function.*;
import java.util.stream.*;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.coords.*;
import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.SpriteID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.*;
import net.runelite.client.game.*;

/**
 * Draws the way to walk, and where the act counts: the nearest tile, with a picture of what to do there, or the edge of the
 * area a person wanders far in. What is drawn is worked out once a tick; the tiles are looked up at each frame, since a
 * scene that loads moves them.
 */
@Singleton
public class WayMarks
{
	private static final float AFTER_THE_TARGETS = -5.25f;
	/** How far from the way a person still has it lead to them. */
	private static final int TILES_FROM_THE_WAY = 15;
	private static final int TILES_A_PERSON_IS_BEHIND = 3;
	/** From the way's end to the middle of the object it leads to. */
	private static final int TILES_TO_AN_OBJECT = 5;
	private static final int STEPS_UP_TO_AN_OBJECT = 200;
	/** In a larger area a person can be too far off to be in the scene. */
	private static final int TILES_A_PERSON_IS_SEEN_OVER = 500;
	private static final OpenRows ON_FOOT = OpenRows.of(List.of(), List.of(), row -> false, row -> 0);
	private static final Stroke DASHES = new BasicStroke(2, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{6, 6}, 0);

	@Inject
	EventBus eventBus;

	@Inject
	Client client;

	@Inject
	ClientThread clientThread;

	@Inject
	ClueHelperConfig config;

	@Inject
	Guide guide;

	@Inject
	ClueInHand clueInHand;

	@Inject
	ItemManager itemManager;

	@Inject
	SpriteManager spriteManager;

	@Inject
	ClueScrollsBox clueScrollsBox;

	@Inject
	SceneFinder sceneFinder;

	@Inject
	Walks walks;

	@Inject
	TargetFinder targetFinder;

	List<WorldPoint> way = List.of();
	/** What is to be clicked now. Null for nothing. */
	Target target;
	/** The next one on the way. Null for none. */
	Course.Crossing crossing;
	/** Who the way leads to while they are in the scene. Null for nobody. */
	NPC person;

	/** The area whose edges are held. Null for none. */
	Area dashed;
	/** Each as the two tiles whose southwest corners it runs between. */
	List<List<WorldPoint>> edges = List.of();

	/** Where to do the act. Null for nowhere. */
	WorldPoint actTile;
	/** The item to use there, or the tab of the emote or the track. Null for none. */
	BufferedImage picture;

	public void start()
	{
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
		// After a tick that is still running, which would hide Clue Scroll's marks again.
		clientThread.invoke(() -> hold(null));
	}

	@Subscribe(priority = AFTER_THE_TARGETS)
	public void onWayAnswered(Routes.WayAnswered answered)
	{
		onGameTick(null);
	}

	@Subscribe(priority = AFTER_THE_TARGETS)
	public void onGameTick(GameTick tick)
	{
		hold(guide.getShown());
	}

	/** @param shown null for nothing */
	private void hold(Guide.Shown shown)
	{
		target = shown == null || shown.getNow() == null ? null : shown.getNow().getSubStep().getTarget();
		crossing = shown == null ? null : shown.getCrossing();
		Area area = target == null ? null : target.getArea();
		List<WorldPoint> wayThere = shown == null ? List.of() : wayTo(target, walkOf(shown));
		targetFinder.findTheDoorsOn(wayThere);
		way = config.path() ? wayThere : List.of();
		dash(area != null && config.path() && target.getNpcs() != null && area.size() > TILES_A_PERSON_IS_SEEN_OVER ? area : null);
		boolean isDoneOnATile = area != null && target.getNpcs() == null && target.getObjects() == null;
		actTile = isDoneOnATile && config.highlight() ? tileToActOn(area, shown.getWalk()) : null;
		picture = actTile == null ? null : pictureOfTheActIn(area);
		clueScrollsBox.hideMarks(target == null || !config.highlight() ? Set.of() : marksOfTheSame(target));
	}

	/** The map has no instance, such as the player's house, so there the walk to an object is found in the scene. */
	private List<WorldPoint> walkOf(Guide.Shown shown)
	{
		boolean isOffTheMap = shown.getWalk().isEmpty() && target != null && client.getTopLevelWorldView().isInstance();
		return isOffTheMap ? sceneFinder.objectOf(target).map(sceneFinder::walkTo).orElse(List.of()) : shown.getWalk();
	}

	/** A person walks about, so the walk to their place is led on to where they stand while they are in the scene. */
	private List<WorldPoint> wayTo(Target target, List<WorldPoint> walk)
	{
		WorldPoint player = client.getLocalPlayer().getWorldLocation();
		List<WorldPoint> way = walk.isEmpty() ? walk : ledFrom(player, walk, walks);
		person = target == null ? null : sceneFinder.npcOf(target).orElse(null);
		return person == null ? way : ledTo(person.getWorldLocation(), way.isEmpty() ? List.of(player) : way, walks);
	}

	/** A teleport lands beside the tile its walk begins at, and the walk from where the player stands comes a tick later. */
	static List<WorldPoint> ledFrom(WorldPoint player, List<WorldPoint> walk, Walks walks)
	{
		return player.equals(walk.get(0)) ? walk : Lists.reverse(ledTo(player, Lists.reverse(walk), walks));
	}

	/** Leaves the walk where the whole way to the person is the shortest. The walk as it is where none of it is near enough on foot. */
	static List<WorldPoint> ledTo(WorldPoint person, List<WorldPoint> walk, Walks walks)
	{
		WalkCosts toThem = walks.costsOnceTo(Area.of(person), ON_FOOT);
		toThem.settleTo(TILES_FROM_THE_WAY);
		return IntStream.range(0, walk.size()).boxed()
			.filter(place -> toThem.halfTicksFrom(walk.get(place)) != WalkCosts.NOT_REACHED)
			.min(Comparator.comparingInt(place -> place + toThem.halfTicksFrom(walk.get(place))))
			.map(place -> Stream.concat(walk.subList(0, place + 1).stream(),
					toThem.courseFrom(walk.get(place)).stream().flatMap(course -> course.getStretches().stream()).flatMap(stretch -> stretch.getTiles().stream()))
				.distinct()
				.collect(Collectors.toList()))
			.orElse(walk);
	}

	/** Clue Scroll's marks of what the plugin marks now. */
	private Set<String> marksOfTheSame(Target target)
	{
		boolean isInTheWorld = actTile != null || target.getNpcs() != null || target.getObjects() != null;
		return Stream.of(isInTheWorld ? ClueScrollsBox.IN_THE_WORLD : null,
				target.getTrack() != null ? ClueScrollsBox.IN_THE_MUSIC_TAB : null,
				target.getEmote() != null ? ClueScrollsBox.IN_THE_EMOTES_TAB : null)
			.filter(Objects::nonNull)
			.collect(Collectors.toSet());
	}

	/** Of the step's own acts, since a walk or gear to put on can come before the one that has a picture. */
	private BufferedImage pictureOfTheActIn(Area area)
	{
		return clueInHand.steps().stream()
			.flatMap(step -> Stream.ofNullable(step.getProgram()).flatMap(List::stream))
			.map(SubStep::getTarget)
			.filter(target -> target != null && area.equals(target.getArea()))
			.map(this::pictureOf)
			.filter(Objects::nonNull)
			.findFirst()
			.orElse(null);
	}

	private BufferedImage pictureOf(Target target)
	{
		return target.getItems() != null ? itemManager.getImage(target.getItems().get(0))
			: target.getEmote() != null ? spriteManager.getSprite(SpriteID.SideIcons.EMOTES, 0)
			: target.getTrack() != null ? spriteManager.getSprite(SpriteID.SideIcons.MUSIC, 0)
			: null;
	}

	/** Where the walk ends, and once the player is there the tile they stand on. Null while the walk ends elsewhere. */
	private WorldPoint tileToActOn(Area area, List<WorldPoint> walk)
	{
		WorldPoint reached = walk.isEmpty() ? client.getLocalPlayer().getWorldLocation() : walk.get(walk.size() - 1);
		return area.contains(reached) ? reached : null;
	}

	private void dash(Area area)
	{
		if (area != dashed)
		{
			dashed = area;
			edges = area == null ? List.of() : area.edgeTiles().stream()
				.flatMap(tile -> sidesAtTheEdge(tile, area))
				.collect(Collectors.toList());
		}
	}

	private static Stream<List<WorldPoint>> sidesAtTheEdge(WorldPoint tile, Area area)
	{
		WorldPoint east = tile.dx(1);
		WorldPoint north = tile.dy(1);
		return Stream.of(
				area.contains(tile.dx(-1)) ? null : List.of(tile, north),
				area.contains(tile.dy(-1)) ? null : List.of(tile, east),
				area.contains(east) ? null : List.of(east, east.dy(1)),
				area.contains(north) ? null : List.of(north, north.dx(1)))
			.filter(Objects::nonNull);
	}

	void drawInTheWorld(Graphics2D graphics)
	{
		graphics.setColor(SceneMarks.OUTLINE);
		graphics.setStroke(InterfaceMarks.LINE);
		drawLine(graphics, wayNow(), this::onTheGround);
		if (actTile != null)
		{
			drawTheTile(graphics, inTheScene(actTile));
		}
		graphics.setStroke(DASHES);
		edges.forEach(edge -> drawLine(graphics, inTheScene(edge), this::onItsCorner));
	}

	void drawOnTheMinimap(Graphics2D graphics)
	{
		graphics.setColor(SceneMarks.OUTLINE);
		graphics.setStroke(InterfaceMarks.LINE);
		Function<LocalPoint, Point> onTheMinimap = tile -> Perspective.localToMinimap(client, tile);
		drawLine(graphics, wayNow(), onTheMinimap);
		targetFinder.getFound().stream()
			.filter(this::isLedTo)
			.forEach(found -> drawLine(graphics, List.of(endOfTheWayTo(found), found.getObject().getLocalLocation()), onTheMinimap));
	}

	boolean isLedTo(Found found)
	{
		LocalPoint end = endOfTheWayTo(found);
		return end != null && found.getNpc() == null
			&& end.distanceTo(found.getObject().getLocalLocation()) <= TILES_TO_AN_OBJECT * Perspective.LOCAL_TILE_SIZE;
	}

	/** Null for no way, for one that ends out of the scene, and for a door on the way, which the line goes through. */
	private LocalPoint endOfTheWayTo(Found found)
	{
		if (crossing != null && found.getTarget() == crossing.getRow().getTarget())
		{
			return isTheLineCutAt(crossing.getTakenAt()) ? inTheScene(crossing.getTakenAt()) : null;
		}
		return way.isEmpty() || found.getTarget() != target ? null : inTheScene(way.get(way.size() - 1));
	}

	/** As at a ladder, which leads to another floor. */
	private boolean isTheLineCutAt(WorldPoint tile)
	{
		int next = way.indexOf(tile) + 1;
		return next > 0 && next < way.size() && inTheScene(way.get(next)) == null;
	}

	/** The last piece of the way, over ground nobody walks on: towards the middle of the object as drawn, until it meets what the object covers. */
	void drawUpTo(Graphics2D graphics, Found found, Predicate<Point> isCovered)
	{
		Point end = onTheGround(endOfTheWayTo(found));
		Shape shape = found.getObject().getClickbox();
		if (end != null && shape != null)
		{
			graphics.setColor(SceneMarks.OUTLINE);
			graphics.setStroke(InterfaceMarks.LINE);
			pointsBetween(end, shape.getBounds())
				.filter(isCovered)
				.findFirst()
				.ifPresent(edge -> graphics.drawLine(end.getX(), end.getY(), edge.getX(), edge.getY()));
		}
	}

	private static Stream<Point> pointsBetween(Point from, Rectangle box)
	{
		double toTheRight = (box.getCenterX() - from.getX()) / STEPS_UP_TO_AN_OBJECT;
		double down = (box.getCenterY() - from.getY()) / STEPS_UP_TO_AN_OBJECT;
		return IntStream.rangeClosed(0, STEPS_UP_TO_AN_OBJECT)
			.mapToObj(step -> new Point((int) (from.getX() + toTheRight * step), (int) (from.getY() + down * step)));
	}

	/** Up to the person as they are drawn: they glide to the tile the way was worked out to, and it ends before a tile they are not at yet. */
	private List<LocalPoint> wayNow()
	{
		List<LocalPoint> tiles = inTheScene(way);
		if (tiles.isEmpty() || person == null || !way.get(way.size() - 1).equals(person.getWorldLocation()))
		{
			return tiles;
		}
		return cutShortAt(person.getLocalLocation(), tiles);
	}

	/** Of the last tiles alone: one further back can lie as near on the other side of a wall. */
	static List<LocalPoint> cutShortAt(LocalPoint drawn, List<LocalPoint> tiles)
	{
		int nearest = IntStream.range(Math.max(0, tiles.size() - TILES_A_PERSON_IS_BEHIND), tiles.size()).boxed()
			.min(Comparator.comparingInt(place -> tiles.get(place) == null ? Integer.MAX_VALUE : drawn.distanceTo(tiles.get(place))))
			.orElseThrow();
		return Stream.concat(tiles.stream().limit(nearest), Stream.of(drawn)).collect(Collectors.toList());
	}

	private List<LocalPoint> inTheScene(List<WorldPoint> tiles)
	{
		return tiles.stream().map(this::inTheScene).collect(Collectors.toList());
	}

	/** From tile to tile, but for where one is on another floor, out of the scene, behind the camera or off the minimap. */
	private void drawLine(Graphics2D graphics, List<LocalPoint> tiles, Function<LocalPoint, Point> onTheScreen)
	{
		Point before = null;
		for (LocalPoint tile : tiles)
		{
			Point now = tile == null ? null : onTheScreen.apply(tile);
			if (before != null && now != null)
			{
				graphics.drawLine(before.getX(), before.getY(), now.getX(), now.getY());
			}
			before = now;
		}
	}

	private void drawTheTile(Graphics2D graphics, LocalPoint tile)
	{
		Polygon outline = tile == null ? null : Perspective.getCanvasTilePoly(client, tile);
		if (outline == null)
		{
			return;
		}
		graphics.draw(outline);
		Point at = picture == null ? null : Perspective.getCanvasImageLocation(client, tile, picture, 0);
		if (at != null)
		{
			graphics.drawImage(picture, at.getX(), at.getY(), null);
		}
	}

	private Point onTheGround(LocalPoint point)
	{
		return Perspective.localToCanvas(client, point, client.getTopLevelWorldView().getPlane());
	}

	private Point onItsCorner(LocalPoint tile)
	{
		return onTheGround(tile.dx(-Perspective.LOCAL_HALF_TILE_SIZE).dy(-Perspective.LOCAL_HALF_TILE_SIZE));
	}

	/** Null on another floor and out of the scene. */
	private LocalPoint inTheScene(WorldPoint tile)
	{
		return LocalPoint.fromWorld(client.getTopLevelWorldView(), tile);
	}
}
