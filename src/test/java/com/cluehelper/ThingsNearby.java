package com.cluehelper;

import com.cluehelper.step.SceneFinder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.inject.Inject;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.NPC;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;

/** Whatever is near the player or on the screen, for a mark to be looked at on. Nothing is read from a clue. */
class ThingsNearby
{
	private static final int TILES_TO_SEARCH = 8;
	private static final int[] MAGIC_TAB_IN_EACH_LAYOUT = {
		InterfaceID.Toplevel.STONE6, InterfaceID.ToplevelOsrsStretch.STONE6, InterfaceID.ToplevelPreEoc.STONE6,
	};

	@Inject
	private Client client;

	Stream<NPC> npcsByDistance()
	{
		LocalPoint player = client.getLocalPlayer().getLocalLocation();
		return client.getTopLevelWorldView().npcs().stream()
			.filter(npc -> npc.getLocalLocation() != null && npc.getConvexHull() != null)
			.sorted(Comparator.comparingInt(npc -> npc.getLocalLocation().distanceTo(player)))
			.map(NPC.class::cast);
	}

	Stream<GameObject> objectsByDistance()
	{
		LocalPoint player = client.getLocalPlayer().getLocalLocation();
		return tilesNearby().stream()
			.flatMap(tile -> Stream.of(tile.getGameObjects()))
			.filter(object -> object != null && !(object.getRenderable() instanceof Actor) && object.getConvexHull() != null)
			.sorted(Comparator.comparingInt(object -> object.getLocalLocation().distanceTo(player)));
	}

	Stream<SceneFinder.ItemOnTheGround> itemsOnTheGroundByDistance()
	{
		LocalPoint player = client.getLocalPlayer().getLocalLocation();
		return tilesNearby().stream()
			.filter(tile -> tile.getItemLayer() != null && tile.getGroundItems() != null)
			.sorted(Comparator.comparingInt(tile -> tile.getLocalLocation().distanceTo(player)))
			.flatMap(tile -> tile.getGroundItems().stream().map(item -> new SceneFinder.ItemOnTheGround(tile.getItemLayer(), item)));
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

	/** The first spell or item there is, or the tab. Empty while it is not in view. */
	Optional<Widget> marked(MarkCase picked)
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
}
