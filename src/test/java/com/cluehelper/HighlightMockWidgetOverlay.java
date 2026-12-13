package com.cluehelper;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Draws one sort of highlight on the game's interface, so its look can be judged there: a spell, a
 * side-panel tab, an inventory item, the path on the minimap.
 */
class HighlightMockWidgetOverlay extends Overlay
{
	private static final int[] MAGIC_TAB_IN_EACH_LAYOUT = {
		InterfaceID.Toplevel.STONE6, InterfaceID.ToplevelOsrsStretch.STONE6, InterfaceID.ToplevelPreEoc.STONE6,
	};
	private static final int HALF_THE_LINE = 1;

	@Inject
	private Client client;

	@Inject
	private ItemManager itemManager;

	@Inject
	private HighlightMockSceneOverlay sceneOverlay;

	private volatile HighlightMockCase picked = HighlightMockCase.NOTHING;

	@Inject
	private HighlightMockWidgetOverlay()
	{
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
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
		graphics.setStroke(HighlightMockSceneOverlay.LINE);
		graphics.setColor(HighlightMockSceneOverlay.COLOR);
		switch (picked)
		{
			case SPELL:
				boxWidget(graphics, firstSpellShown());
				break;
			case TAB:
				IntStream.of(MAGIC_TAB_IN_EACH_LAYOUT).forEach(tab -> boxWidget(graphics, client.getWidget(tab)));
				break;
			case INVENTORY_ITEM:
				outlineFirstInventoryItem(graphics);
				break;
			case PATH:
				drawPathOnMinimap(graphics, sceneOverlay.exampleTilesAhead());
				break;
			default:
				break;
		}
		return null;
	}

	private void boxWidget(Graphics2D graphics, Widget widget)
	{
		if (widget != null && !widget.isHidden())
		{
			Rectangle inside = widget.getBounds();
			inside.grow(-HALF_THE_LINE, -HALF_THE_LINE);
			graphics.draw(inside);
		}
	}

	private Widget firstSpellShown()
	{
		Widget spells = client.getWidget(InterfaceID.MagicSpellbook.SPELLLAYER);
		if (spells == null || spells.isHidden())
		{
			return null;
		}
		return Stream.of(spells.getStaticChildren(), spells.getDynamicChildren())
			.flatMap(Stream::of)
			.filter(spell -> !spell.isHidden() && spell.getBounds().width > 0)
			.findFirst()
			.orElse(null);
	}

	private void outlineFirstInventoryItem(Graphics2D graphics)
	{
		Widget inventory = client.getWidget(InterfaceID.Inventory.ITEMS);
		if (inventory == null || inventory.isHidden())
		{
			return;
		}
		for (Widget slot : inventory.getDynamicChildren())
		{
			if (slot.getItemId() > 0 && slot.getItemQuantity() > 0)
			{
				Rectangle bounds = slot.getBounds();
				graphics.drawImage(
					itemManager.getItemOutline(slot.getItemId(), slot.getItemQuantity(), HighlightMockSceneOverlay.COLOR),
					bounds.x, bounds.y, null);
				return;
			}
		}
	}

	private void drawPathOnMinimap(Graphics2D graphics, List<LocalPoint> tiles)
	{
		List<Point> onMinimap = tiles.stream()
			.map(tile -> Perspective.localToMinimap(client, tile))
			.filter(Objects::nonNull)
			.collect(Collectors.toList());
		for (int i = 1; i < onMinimap.size(); i++)
		{
			graphics.drawLine(onMinimap.get(i - 1).getX(), onMinimap.get(i - 1).getY(),
				onMinimap.get(i).getX(), onMinimap.get(i).getY());
		}
	}
}
