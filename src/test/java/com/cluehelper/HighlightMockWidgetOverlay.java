package com.cluehelper;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;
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
@Singleton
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
			case TAB:
				marked(picked).ifPresent(part -> boxWidget(graphics, part));
				break;
			case INVENTORY_ITEM:
				marked(picked).ifPresent(slot -> outlineItem(graphics, slot));
				break;
			case PATH:
				drawPathOnMinimap(graphics, sceneOverlay.exampleTilesAhead());
				break;
			default:
				break;
		}
		return null;
	}

	/** The first spell or item there is, or the tab. Empty while it is not in view. */
	Optional<Widget> marked(HighlightMockCase picked)
	{
		switch (picked)
		{
			case SPELL:
				return partsOf(InterfaceID.MagicSpellbook.SPELLLAYER).filter(spell -> spell.getBounds().width > 0).findFirst();
			case INVENTORY_ITEM:
				return partsOf(InterfaceID.Inventory.ITEMS).filter(slot -> slot.getItemId() > 0 && slot.getItemQuantity() > 0).findFirst();
			case TAB:
				return IntStream.of(MAGIC_TAB_IN_EACH_LAYOUT).mapToObj(client::getWidget)
					.filter(tab -> tab != null && !tab.isHidden()).findFirst();
			default:
				return Optional.empty();
		}
	}

	private Stream<Widget> partsOf(int component)
	{
		Widget widget = client.getWidget(component);
		return widget == null || widget.isHidden() ? Stream.empty()
			: Stream.of(widget.getStaticChildren(), widget.getDynamicChildren()).flatMap(Stream::of).filter(part -> !part.isHidden());
	}

	private static void boxWidget(Graphics2D graphics, Widget widget)
	{
		Rectangle inside = widget.getBounds();
		inside.grow(-HALF_THE_LINE, -HALF_THE_LINE);
		graphics.draw(inside);
	}

	private void outlineItem(Graphics2D graphics, Widget slot)
	{
		graphics.drawImage(itemManager.getItemOutline(slot.getItemId(), slot.getItemQuantity(), HighlightMockSceneOverlay.COLOR),
			slot.getBounds().x, slot.getBounds().y, null);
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
