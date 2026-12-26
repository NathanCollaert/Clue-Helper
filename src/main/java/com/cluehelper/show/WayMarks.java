package com.cluehelper.show;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.Guide;
import com.cluehelper.model.*;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Stroke;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.function.Function;
import java.util.stream.*;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.coords.*;
import net.runelite.api.events.GameTick;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.*;
import net.runelite.client.game.ItemManager;

/**
 * Draws the way to walk, and where the act counts: the nearest tile with the item to use there, or the edge of the area
 * for an act without an item. What is drawn is worked out once a tick; the tiles are looked up at each frame, since a
 * scene that loads moves them.
 */
@Singleton
public class WayMarks
{
	private static final float AFTER_THE_GUIDE = -5;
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
	ItemManager itemManager;

	@Inject
	ClueScrollsBox clueScrollsBox;

	List<WorldPoint> way = List.of();

	/** The area whose edges are held. Null for none. */
	Area dashed;
	/** Each as the two tiles whose southwest corners it runs between. */
	List<List<WorldPoint>> edges = List.of();

	/** Where the item is used. Null for nowhere. */
	WorldPoint itemTile;
	int item;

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

	@Subscribe(priority = AFTER_THE_GUIDE)
	public void onGameTick(GameTick tick)
	{
		hold(guide.getShown());
	}

	/** @param shown null for nothing */
	private void hold(Guide.Shown shown)
	{
		Target target = shown == null || shown.getNow() == null ? null : shown.getNow().getSubStep().getTarget();
		Area area = target == null ? null : target.getArea();
		way = shown != null && config.path() ? shown.getWalk() : List.of();
		List<Integer> items = area == null ? null : itemsUsedIn(area, shown);
		dash(items == null && config.path() ? area : null);
		itemTile = items == null || !config.highlight() ? null : tileToUseItOn(area, shown.getWalk());
		if (itemTile != null)
		{
			item = items.get(0);
		}
		clueScrollsBox.hideMarks(target == null || !config.highlight() ? Set.of() : marksOfTheSame(target));
	}

	/** Clue Scroll's marks of what the plugin marks now. */
	private Set<String> marksOfTheSame(Target target)
	{
		boolean isInTheWorld = itemTile != null || target.getNpcs() != null || target.getObjects() != null;
		return isInTheWorld ? Set.of(ClueScrollsBox.IN_THE_WORLD)
			: target.getTrack() != null ? Set.of(ClueScrollsBox.IN_THE_MUSIC_TAB)
			: target.getEmote() != null ? Set.of(ClueScrollsBox.IN_THE_EMOTES_TAB)
			: Set.of();
	}

	/** On the walk to the area the act is the sub-step after. Null where no item is used there. */
	private static List<Integer> itemsUsedIn(Area area, Guide.Shown shown)
	{
		return Stream.of(shown.getNow().getSubStep(), shown.getAfter())
			.map(subStep -> subStep == null ? null : subStep.getTarget())
			.filter(target -> target != null && target.getItems() != null && area.equals(target.getArea()))
			.map(Target::getItems)
			.findFirst()
			.orElse(null);
	}

	/** Where the walk ends, and once the player is there the tile they stand on. Null while the walk ends elsewhere. */
	private WorldPoint tileToUseItOn(Area area, List<WorldPoint> walk)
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
		drawLine(graphics, way, this::onTheGround);
		if (itemTile != null)
		{
			drawTheItem(graphics, inTheScene(itemTile));
		}
		graphics.setStroke(DASHES);
		edges.forEach(edge -> drawLine(graphics, edge, this::onItsCorner));
	}

	void drawOnTheMinimap(Graphics2D graphics)
	{
		graphics.setColor(SceneMarks.OUTLINE);
		graphics.setStroke(InterfaceMarks.LINE);
		drawLine(graphics, way, tile -> Perspective.localToMinimap(client, tile));
	}

	/** From tile to tile, but for where one is on another floor, out of the scene, behind the camera or off the minimap. */
	private void drawLine(Graphics2D graphics, List<WorldPoint> tiles, Function<LocalPoint, Point> onTheScreen)
	{
		Point before = null;
		for (WorldPoint tile : tiles)
		{
			LocalPoint inTheScene = inTheScene(tile);
			Point now = inTheScene == null ? null : onTheScreen.apply(inTheScene);
			if (before != null && now != null)
			{
				graphics.drawLine(before.getX(), before.getY(), now.getX(), now.getY());
			}
			before = now;
		}
	}

	private void drawTheItem(Graphics2D graphics, LocalPoint tile)
	{
		Polygon outline = tile == null ? null : Perspective.getCanvasTilePoly(client, tile);
		if (outline == null)
		{
			return;
		}
		graphics.draw(outline);
		BufferedImage picture = itemManager.getImage(item);
		Point at = Perspective.getCanvasImageLocation(client, tile, picture, 0);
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
