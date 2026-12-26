package com.cluehelper;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.Comparator;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.TileItem;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.outline.ModelOutlineRenderer;

/** Outlines the nearest item on the ground: the one approved mark that the plugin does not draw itself. */
@Singleton
class GroundItemMock extends Overlay
{
	private static final Color COLOR = new Color(64, 208, 255);
	private static final int OUTLINE_WIDTH = 2;
	private static final int OUTLINE_FEATHER = 2;

	@Inject
	private Client client;

	@Inject
	private ThingsNearby thingsNearby;

	@Inject
	private ModelOutlineRenderer modelOutlineRenderer;

	private volatile boolean isShown;

	@Inject
	private GroundItemMock()
	{
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	void show(boolean isShown)
	{
		this.isShown = isShown;
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (isShown && client.getLocalPlayer() != null)
		{
			outlineNearestItemOnTheGround();
		}
		return null;
	}

	private void outlineNearestItemOnTheGround()
	{
		LocalPoint player = client.getLocalPlayer().getLocalLocation();
		thingsNearby.tilesNearby().stream()
			.filter(tile -> tile.getItemLayer() != null && tile.getGroundItems() != null && !tile.getGroundItems().isEmpty())
			.min(Comparator.comparingInt(tile -> tile.getLocalLocation().distanceTo(player)))
			.ifPresent(tile ->
			{
				TileItem top = tile.getGroundItems().get(tile.getGroundItems().size() - 1);
				modelOutlineRenderer.drawOutline(tile.getItemLayer(), top, OUTLINE_WIDTH, COLOR, OUTLINE_FEATHER);
			});
	}
}
