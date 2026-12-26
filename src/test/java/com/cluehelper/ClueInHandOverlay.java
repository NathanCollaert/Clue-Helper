package com.cluehelper;

import com.cluehelper.model.Step;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Stroke;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/** Draws where each step of the clue in hand counts: the edge of its area, or its one tile where it has no area. */
class ClueInHandOverlay extends Overlay
{
	private static final Color COLOR = new Color(64, 208, 255);
	private static final Stroke LINE = new BasicStroke(2);

	@Inject
	private Client client;

	private volatile List<Step> steps = List.of();

	@Inject
	private ClueInHandOverlay()
	{
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	void show(List<Step> steps)
	{
		this.steps = steps;
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		graphics.setColor(COLOR);
		graphics.setStroke(LINE);
		for (Step step : steps)
		{
			tilesToDraw(step).forEach(tile -> drawTile(graphics, tile));
		}
		return null;
	}

	private static List<WorldPoint> tilesToDraw(Step step)
	{
		if (step.getArea() != null)
		{
			return step.getArea().edgeTiles();
		}
		return step.getTile() == null ? List.of() : List.of(step.getTile());
	}

	private void drawTile(Graphics2D graphics, WorldPoint tile)
	{
		LocalPoint inScene = LocalPoint.fromWorld(client.getTopLevelWorldView(), tile);
		if (inScene == null || tile.getPlane() != client.getTopLevelWorldView().getPlane())
		{
			return;
		}
		Polygon outline = Perspective.getCanvasTilePoly(client, inScene);
		if (outline != null)
		{
			graphics.draw(outline);
		}
	}
}
