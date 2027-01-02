package com.cluehelper.show;

import com.cluehelper.show.TargetFinder.Found;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.BitSet;
import java.util.stream.IntStream;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.gameval.SpriteID;
import net.runelite.api.geometry.SimplePolygon;
import net.runelite.api.model.Jarvis;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.ui.overlay.*;
import net.runelite.client.ui.overlay.outline.ModelOutlineRenderer;

/**
 * Outlines what is to be clicked in the game's world, over the way there: in blue and filled for a left click, in pink for a
 * right click. Who is to be killed has the game's combat swords on them.
 */
@Singleton
public class SceneMarks extends Overlay
{
	static final Color OUTLINE = new Color(64, 208, 255);
	static final Color RIGHT_CLICK = new Color(255, 92, 205);
	/** On the light paper of the chat box, where the other blue is hard to read. */
	static final Color ANSWER = Color.BLUE;
	static final Color FILL = new Color(64, 208, 255, 64);
	private static final int OUTLINE_WIDTH = 2;
	private static final int OUTLINE_FEATHER = 2;
	private static final int STEPS_TO_THE_EDGE = 200;
	private static final int BEHIND_THE_CAMERA = Integer.MIN_VALUE;
	/** The outline leaves out faces the game hardly draws; so does the fill, or it would reach past the outline. */
	private static final int NOT_SEEN_THROUGH = 254;

	@Inject
	OverlayManager overlayManager;

	@Inject
	Client client;

	@Inject
	ModelOutlineRenderer outlineRenderer;

	@Inject
	SpriteManager spriteManager;

	@Inject
	TargetFinder targetFinder;

	@Inject
	MenuMarks menuMarks;

	@Inject
	WayMarks wayMarks;

	/** The pixels of the canvas a shape takes, row after row. Kept between frames to make nothing new at each. */
	final BitSet covered = new BitSet();

	/**
	 * The shape of what has no face the game draws, which the outline renderer leaves out: a gap to jump, or the Wilderness
	 * Ditch, a flat shape with its back to the sky over the ditch the player sees. Null for everything else.
	 */
	SimplePolygon neverDrawn;

	public void start()
	{
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
		overlayManager.add(this);
	}

	public void stop()
	{
		overlayManager.remove(this);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		wayMarks.drawInTheWorld(graphics);
		targetFinder.getFound().forEach(found -> mark(graphics, found));
		return null;
	}

	private void mark(Graphics2D graphics, Found found)
	{
		NPC npc = found.getNpc();
		// One that left since the tick has no definition any more, and asking it for its model throws.
		if (npc != null && npc.getComposition() == null)
		{
			return;
		}
		boolean isLedTo = wayMarks.isLedTo(found);
		boolean isLeftClick = menuMarks.isLeftClick(found);
		// Not on a door on the way, which has no list, nor under the list once it is open.
		String hotkey = found.getTarget().getChoice() != null && targetFinder.getParts().isEmpty() ? targetFinder.getHotkey() : null;
		covered.clear();
		neverDrawn = null;
		if (npc == null)
		{
			cover(found.getObject());
		}
		else
		{
			cover(npc);
		}
		Color color = isLeftClick || found.isReadiedFirst() ? OUTLINE : RIGHT_CLICK;
		if (isLedTo && !covered.isEmpty())
		{
			wayMarks.drawUpTo(graphics, found, color, this::edgeFrom);
		}
		if (isLeftClick)
		{
			fillWhatIsCovered(graphics);
		}
		if (neverDrawn != null)
		{
			graphics.setColor(color);
			graphics.setStroke(new BasicStroke(OUTLINE_WIDTH));
			graphics.draw(neverDrawn);
		}
		else if (npc != null)
		{
			outlineRenderer.drawOutline(npc, OUTLINE_WIDTH, color, OUTLINE_FEATHER);
		}
		else if (found.getItem() != null)
		{
			outlineRenderer.drawOutline((ItemLayer) found.getObject(), found.getItem(), OUTLINE_WIDTH, color, OUTLINE_FEATHER);
		}
		else
		{
			outlineRenderer.drawOutline(found.getObject(), OUTLINE_WIDTH, color, OUTLINE_FEATHER);
		}
		if (hotkey != null && !covered.isEmpty())
		{
			Point middle = averageCoveredPoint();
			KeyCap.draw(graphics, hotkey, middle.getX() - KeyCap.widthOf(graphics, hotkey) / 2, middle.getY() - KeyCap.HEIGHT / 2);
		}
		if (npc != null && found.getTarget().isAKill() && !covered.isEmpty())
		{
			drawSwords(graphics);
		}
	}

	private void drawSwords(Graphics2D graphics)
	{
		BufferedImage swords = spriteManager.getSprite(SpriteID.SideIcons.COMBAT, 0);
		// Not there until the game has loaded it.
		if (swords != null)
		{
			Point middle = averageCoveredPoint();
			graphics.drawImage(swords, middle.getX() - swords.getWidth() / 2, middle.getY() - swords.getHeight() / 2, null);
		}
	}

	private void cover(NPC npc)
	{
		LocalPoint at = npc.getLocalLocation();
		int ground = Perspective.getFootprintTileHeight(client, at, npc.getWorldView().getPlane(), npc.getFootprintSize());
		cover(npc, npc.getWorldView(), at.getX(), at.getY(), ground, npc.getCurrentOrientation());
	}

	private void cover(TileObject object)
	{
		if (object instanceof GameObject)
		{
			GameObject thing = (GameObject) object;
			cover(object, thing.getRenderable(), 0, 0, thing.getModelOrientation());
		}
		else if (object instanceof GroundObject)
		{
			cover(object, ((GroundObject) object).getRenderable(), 0, 0, 0);
		}
		else if (object instanceof WallObject)
		{
			WallObject wall = (WallObject) object;
			cover(object, wall.getRenderable1(), 0, 0, 0);
			cover(object, wall.getRenderable2(), 0, 0, 0);
		}
		else if (object instanceof DecorativeObject)
		{
			DecorativeObject decoration = (DecorativeObject) object;
			cover(object, decoration.getRenderable(), decoration.getXOffset(), decoration.getYOffset(), 0);
			cover(object, decoration.getRenderable2(), decoration.getXOffset2(), decoration.getYOffset2(), 0);
		}
	}

	private void cover(TileObject object, Renderable renderable, int xOffset, int yOffset, int orientation)
	{
		cover(renderable, object.getWorldView(), object.getX() + xOffset, object.getY() + yOffset, object.getZ(), orientation);
	}

	private void cover(Renderable renderable, WorldView world, int x, int y, int ground, int orientation)
	{
		// Scenery that never moves is its own model; asking it for one gives nothing.
		Model model = renderable == null || renderable instanceof Model ? (Model) renderable : renderable.getModel();
		if (model == null)
		{
			return;
		}
		int corners = model.getVerticesCount();
		int[] screenX = new int[corners];
		int[] screenY = new int[corners];
		Perspective.modelToCanvas(client, world, corners, x, y, ground - renderable.getAnimationHeightOffset(),
			orientation, model.getVerticesX(), model.getVerticesZ(), model.getVerticesY(), screenX, screenY);
		byte[] transparencies = model.getFaceTransparencies();
		for (int face = 0; face < model.getFaceCount(); face++)
		{
			int a = model.getFaceIndices1()[face];
			int b = model.getFaceIndices2()[face];
			int c = model.getFaceIndices3()[face];
			boolean isInView = screenY[a] != BEHIND_THE_CAMERA && screenY[b] != BEHIND_THE_CAMERA && screenY[c] != BEHIND_THE_CAMERA;
			boolean isTurnedToTheCamera = (screenY[b] - screenY[a]) * (screenX[c] - screenX[b])
				> (screenX[b] - screenX[a]) * (screenY[c] - screenY[b]);
			boolean isDrawn = transparencies == null || (transparencies[face] & 0xff) < NOT_SEEN_THROUGH;
			if (isInView && isTurnedToTheCamera && isDrawn)
			{
				coverFace(new int[]{screenX[a], screenX[b], screenX[c]}, new int[]{screenY[a], screenY[b], screenY[c]});
			}
		}
		if (covered.isEmpty())
		{
			neverDrawn = Jarvis.convexHull(screenX, screenY);
			coverNeverDrawn();
		}
	}

	private void coverNeverDrawn()
	{
		for (int corner = 2; neverDrawn != null && corner < neverDrawn.size(); corner++)
		{
			coverFace(new int[]{neverDrawn.getX(0), neverDrawn.getX(corner - 1), neverDrawn.getX(corner)},
				new int[]{neverDrawn.getY(0), neverDrawn.getY(corner - 1), neverDrawn.getY(corner)});
		}
	}

	/** Each row from the leftmost to the rightmost of its edges. Java's own fill of so many faces takes four times as long. */
	private void coverFace(int[] x, int[] y)
	{
		int width = client.getCanvasWidth();
		int bottom = Math.min(client.getCanvasHeight() - 1, Math.max(y[0], Math.max(y[1], y[2])));
		for (int row = Math.max(0, Math.min(y[0], Math.min(y[1], y[2]))); row <= bottom; row++)
		{
			int left = width;
			int right = -1;
			for (int from = 0; from < x.length; from++)
			{
				int to = (from + 1) % x.length;
				if (row >= Math.min(y[from], y[to]) && row <= Math.max(y[from], y[to]))
				{
					int edge = y[from] == y[to] ? x[from]
						: (int) (x[from] + (long) (x[to] - x[from]) * (row - y[from]) / (y[to] - y[from]));
					left = Math.min(left, edge);
					right = Math.max(right, edge);
				}
			}
			left = Math.max(left, 0);
			right = Math.min(right, width - 1);
			if (left <= right)
			{
				covered.set(row * width + left, row * width + right + 1);
			}
		}
	}

	/** The first point covered on the line to the middle. */
	private Point edgeFrom(Point from)
	{
		Point middle = middleOfWhatIsCovered();
		return IntStream.range(0, STEPS_TO_THE_EDGE)
			.mapToObj(step -> new Point(from.getX() + (middle.getX() - from.getX()) * step / STEPS_TO_THE_EDGE,
				from.getY() + (middle.getY() - from.getY()) * step / STEPS_TO_THE_EDGE))
			.filter(this::isCovered)
			.findFirst()
			.orElse(middle);
	}

	/** Always a covered point. The middle of the click box need not be one: it reaches around faces the game hardly draws. */
	private Point middleOfWhatIsCovered()
	{
		int width = client.getCanvasWidth();
		int row = (covered.nextSetBit(0) / width + covered.length() / width) / 2 * width;
		int middle = covered.nextSetBit((covered.nextSetBit(row) + covered.previousSetBit(row + width - 1)) / 2);
		return new Point(middle % width, middle / width);
	}

	/** Holds still while the camera moves, as loose bits of the shape weigh little. Need not be a covered point. */
	private Point averageCoveredPoint()
	{
		int width = client.getCanvasWidth();
		return new Point((int) covered.stream().map(pixel -> pixel % width).average().orElseThrow(),
			(int) covered.stream().map(pixel -> pixel / width).average().orElseThrow());
	}

	private boolean isCovered(Point point)
	{
		int width = client.getCanvasWidth();
		return point.getX() >= 0 && point.getX() < width && point.getY() >= 0 && covered.get(point.getY() * width + point.getX());
	}

	private void fillWhatIsCovered(Graphics2D graphics)
	{
		int width = client.getCanvasWidth();
		graphics.setColor(FILL);
		int to;
		for (int from = covered.nextSetBit(0); from >= 0; from = covered.nextSetBit(to))
		{
			int row = from / width;
			to = Math.min(covered.nextClearBit(from), (row + 1) * width);
			graphics.fillRect(from % width, row, to - from, 1);
		}
	}
}
