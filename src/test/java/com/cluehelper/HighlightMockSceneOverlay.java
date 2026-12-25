package com.cluehelper;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.Model;
import net.runelite.api.NPC;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.Renderable;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.outline.ModelOutlineRenderer;

/**
 * Draws one sort of highlight in the game's world, so its look can be judged there. The target is
 * whatever is near the player; nothing is read from a clue.
 */
@Singleton
class HighlightMockSceneOverlay extends Overlay
{
	static final Color COLOR = new Color(64, 208, 255);
	static final Stroke LINE = new BasicStroke(2);
	private static final Stroke DASHES = new BasicStroke(
		2, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{6, 6}, 0);
	private static final float FILL_OPACITY = 0.25f;
	private static final int NOT_ON_SCREEN = Integer.MIN_VALUE;
	private static final int OUTLINE_WIDTH = 2;
	private static final int OUTLINE_FEATHER = 2;
	private static final int TILES_TO_SEARCH = 8;
	private static final int TILES_IN_THE_PATH = 6;
	private static final int TILES_TO_THE_MARKED_TILE = 3;
	private static final int TILES_ACROSS_THE_AREA = 5;

	@Inject
	private Client client;

	@Inject
	private ItemManager itemManager;

	@Inject
	private ModelOutlineRenderer modelOutlineRenderer;

	private volatile HighlightMockCase picked = HighlightMockCase.NOTHING;

	@Inject
	private HighlightMockSceneOverlay()
	{
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	void show(HighlightMockCase picked)
	{
		this.picked = picked;
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (client.getLocalPlayer() == null)
		{
			return null;
		}
		graphics.setStroke(LINE);
		switch (picked)
		{
			case NPC_OUTLINE:
				nearestNpc().ifPresent(npc -> modelOutlineRenderer.drawOutline(npc, OUTLINE_WIDTH, COLOR, OUTLINE_FEATHER));
				break;
			case NPC_FILL:
				nearestNpc().ifPresent(npc ->
				{
					LocalPoint at = npc.getLocalLocation();
					int height = Perspective.getTileHeight(client, at, client.getTopLevelWorldView().getPlane());
					fillModel(graphics, npc.getModel(), at.getX(), at.getY(), height, npc.getCurrentOrientation());
					modelOutlineRenderer.drawOutline(npc, OUTLINE_WIDTH, COLOR, OUTLINE_FEATHER);
				});
				break;
			case OBJECT_OUTLINE:
				nearestObject().ifPresent(
					object -> modelOutlineRenderer.drawOutline(object, OUTLINE_WIDTH, COLOR, OUTLINE_FEATHER));
				break;
			case OBJECT_FILL:
				nearestObject().ifPresent(object ->
				{
					fillModel(graphics, modelOf(object.getRenderable()),
						object.getX(), object.getY(), object.getZ(), object.getModelOrientation());
					modelOutlineRenderer.drawOutline(object, OUTLINE_WIDTH, COLOR, OUTLINE_FEATHER);
				});
				break;
			case TILE_WITH_SPADE:
				drawTileWithItem(graphics, tileAhead(TILES_TO_THE_MARKED_TILE), ItemID.SPADE);
				break;
			case AREA:
				drawDashedArea(graphics, tileAhead(TILES_TO_THE_MARKED_TILE), TILES_ACROSS_THE_AREA);
				break;
			case GROUND_ITEM:
				outlineNearestItemOnTheGround();
				break;
			case PATH:
				drawPathOnGround(graphics, exampleTilesAhead());
				break;
			default:
				break;
		}
		return null;
	}

	Optional<NPC> nearestNpc()
	{
		return npcsByDistance().findFirst();
	}

	Stream<NPC> npcsByDistance()
	{
		LocalPoint player = client.getLocalPlayer().getLocalLocation();
		return client.getTopLevelWorldView().npcs().stream()
			.filter(npc -> npc.getLocalLocation() != null && npc.getConvexHull() != null)
			.sorted(Comparator.comparingInt(npc -> npc.getLocalLocation().distanceTo(player)))
			.map(NPC.class::cast);
	}

	private Optional<GameObject> nearestObject()
	{
		return objectsByDistance().findFirst();
	}

	Stream<GameObject> objectsByDistance()
	{
		LocalPoint player = client.getLocalPlayer().getLocalLocation();
		return tilesNearby().stream()
			.flatMap(tile -> Stream.of(tile.getGameObjects()))
			.filter(object -> object != null && !(object.getRenderable() instanceof Actor) && object.getConvexHull() != null)
			.sorted(Comparator.comparingInt(object -> object.getLocalLocation().distanceTo(player)));
	}

	private void outlineNearestItemOnTheGround()
	{
		LocalPoint player = client.getLocalPlayer().getLocalLocation();
		tilesNearby().stream()
			.filter(tile -> tile.getItemLayer() != null && tile.getGroundItems() != null && !tile.getGroundItems().isEmpty())
			.min(Comparator.comparingInt(tile -> tile.getLocalLocation().distanceTo(player)))
			.ifPresent(tile ->
			{
				TileItem top = tile.getGroundItems().get(tile.getGroundItems().size() - 1);
				modelOutlineRenderer.drawOutline(tile.getItemLayer(), top, OUTLINE_WIDTH, COLOR, OUTLINE_FEATHER);
			});
	}

	private List<Tile> tilesNearby()
	{
		WorldView worldView = client.getTopLevelWorldView();
		Tile[][] tiles = worldView.getScene().getTiles()[worldView.getPlane()];
		LocalPoint player = client.getLocalPlayer().getLocalLocation();
		int reach = TILES_TO_SEARCH;
		List<Tile> nearby = new ArrayList<>();
		for (int x = Math.max(0, player.getSceneX() - reach); x <= Math.min(tiles.length - 1, player.getSceneX() + reach); x++)
		{
			for (int y = Math.max(0, player.getSceneY() - reach); y <= Math.min(tiles[x].length - 1, player.getSceneY() + reach); y++)
			{
				if (tiles[x][y] != null)
				{
					nearby.add(tiles[x][y]);
				}
			}
		}
		return nearby;
	}

	private void outline(Graphics2D graphics, Shape shape)
	{
		if (shape != null)
		{
			graphics.setColor(COLOR);
			graphics.draw(shape);
		}
	}

	// A piece of scenery that never moves is its own model; asking it for one gives nothing.
	private static Model modelOf(Renderable renderable)
	{
		return renderable instanceof Model ? (Model) renderable : renderable.getModel();
	}

	/**
	 * Fills a model's own shape: every triangle is drawn solid into a picture of its own, which is
	 * then laid over the game lightly. Drawn straight onto the game, overlapping triangles would add up.
	 */
	private void fillModel(Graphics2D graphics, Model model, int x, int y, int height, int orientation)
	{
		if (model == null)
		{
			return;
		}
		int[] screenX = new int[model.getVerticesCount()];
		int[] screenY = new int[model.getVerticesCount()];
		Perspective.modelToCanvas(client, client.getTopLevelWorldView(), model.getVerticesCount(), x, y, height,
			orientation, model.getVerticesX(), model.getVerticesZ(), model.getVerticesY(), screenX, screenY);

		Rectangle view = new Rectangle(
			client.getViewportXOffset(), client.getViewportYOffset(), client.getViewportWidth(), client.getViewportHeight());
		BufferedImage solidShape = new BufferedImage(view.width, view.height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D shape = solidShape.createGraphics();
		shape.translate(-view.x, -view.y);
		shape.setColor(COLOR);
		for (int face = 0; face < model.getFaceCount(); face++)
		{
			int a = model.getFaceIndices1()[face];
			int b = model.getFaceIndices2()[face];
			int c = model.getFaceIndices3()[face];
			boolean allInFrontOfTheCamera = screenX[a] != NOT_ON_SCREEN && screenX[b] != NOT_ON_SCREEN && screenX[c] != NOT_ON_SCREEN;
			if (allInFrontOfTheCamera)
			{
				shape.fillPolygon(
					new int[]{screenX[a], screenX[b], screenX[c]}, new int[]{screenY[a], screenY[b], screenY[c]}, 3);
			}
		}
		shape.dispose();

		Composite before = graphics.getComposite();
		graphics.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, FILL_OPACITY));
		graphics.drawImage(solidShape, view.x, view.y, null);
		graphics.setComposite(before);
	}

	private void drawTileWithItem(Graphics2D graphics, LocalPoint tile, int itemId)
	{
		outline(graphics, Perspective.getCanvasTilePoly(client, tile));
		BufferedImage item = itemManager.getImage(itemId);
		Point itemOnTile = Perspective.getCanvasImageLocation(client, tile, item, 0);
		if (itemOnTile != null)
		{
			graphics.drawImage(item, itemOnTile.getX(), itemOnTile.getY(), null);
		}
	}

	private void drawDashedArea(Graphics2D graphics, LocalPoint middle, int tilesAcross)
	{
		Polygon area = Perspective.getCanvasTileAreaPoly(client, middle, tilesAcross);
		graphics.setStroke(DASHES);
		outline(graphics, area);
	}

	private void drawPathOnGround(Graphics2D graphics, List<LocalPoint> tiles)
	{
		int plane = client.getTopLevelWorldView().getPlane();
		List<Point> onScreen = tiles.stream()
			.map(tile -> Perspective.localToCanvas(client, tile, plane))
			.filter(Objects::nonNull)
			.collect(Collectors.toList());
		graphics.setColor(COLOR);
		for (int i = 1; i < onScreen.size(); i++)
		{
			graphics.drawLine(onScreen.get(i - 1).getX(), onScreen.get(i - 1).getY(),
				onScreen.get(i).getX(), onScreen.get(i).getY());
		}
	}

	List<LocalPoint> exampleTilesAhead()
	{
		return IntStream.rangeClosed(0, TILES_IN_THE_PATH).mapToObj(this::tileAhead).collect(Collectors.toList());
	}

	// From the player's tile, not from where the player is drawn: between two tiles that is off the grid.
	LocalPoint tileAhead(int tilesNorth)
	{
		WorldPoint ahead = client.getLocalPlayer().getWorldLocation().dy(tilesNorth);
		return LocalPoint.fromWorld(client.getTopLevelWorldView(), ahead);
	}
}
