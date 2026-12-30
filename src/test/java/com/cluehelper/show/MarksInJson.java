package com.cluehelper.show;

import com.cluehelper.show.PartFinder.Part;
import com.cluehelper.show.TargetFinder.Found;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.util.List;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;

/**
 * What the plugin holds to mark, for a recording and the game log. A thing out of view or behind a closed list is held all
 * the same.
 */
@Singleton
public class MarksInJson
{
	@Inject
	private TargetFinder targetFinder;

	@Inject
	private MenuMarks menuMarks;

	@Inject
	private WayMarks wayMarks;

	/** Null for nothing marked. */
	public JsonObject now()
	{
		JsonObject marks = new JsonObject();
		addUnlessEmpty(marks, "things", things());
		addUnlessEmpty(marks, "parts", parts());
		List<WorldPoint> way = heldByWayMarks("way");
		if (!way.isEmpty())
		{
			marks.addProperty("way", walkInWords(way));
		}
		WorldPoint actTile = heldByWayMarks("actTile");
		if (actTile != null)
		{
			marks.addProperty("tile", inWords(actTile) + (heldByWayMarks("picture") == null ? "" : " with a picture"));
		}
		List<?> edges = heldByWayMarks("edges");
		if (!edges.isEmpty())
		{
			marks.addProperty("dashedSides", edges.size());
		}
		return marks.size() == 0 ? null : marks;
	}

	@SuppressWarnings("unchecked")
	private <T> T heldByWayMarks(String field)
	{
		try
		{
			Field held = WayMarks.class.getDeclaredField(field);
			held.setAccessible(true);
			return (T) held.get(wayMarks);
		}
		catch (ReflectiveOperationException renamed)
		{
			throw new IllegalStateException("WayMarks holds what it draws under another name now", renamed);
		}
	}

	/** Of a walk only its number of tiles and its two ends. Empty for no walk. */
	public static String walkInWords(List<WorldPoint> walk)
	{
		return walk.isEmpty() ? "" : walk.size() + " tiles, " + inWords(walk.get(0)) + " to " + inWords(walk.get(walk.size() - 1));
	}

	private static String inWords(WorldPoint tile)
	{
		return tile.getX() + " " + tile.getY() + " " + tile.getPlane();
	}

	private static void addUnlessEmpty(JsonObject marks, String name, JsonArray held)
	{
		if (held.size() > 0)
		{
			marks.add(name, held);
		}
	}

	private JsonArray things()
	{
		JsonArray things = new JsonArray();
		for (Found found : targetFinder.getFound())
		{
			JsonObject thing = new JsonObject();
			thing.addProperty("kind", found.getNpc() != null ? "NPC" : found.getItem() != null ? "item on the ground" : "object");
			thing.addProperty("id", found.getId());
			thing.addProperty("form", menuMarks.isLeftClick(found) ? "filled" : "outlined");
			things.add(thing);
		}
		return things;
	}

	private JsonArray parts()
	{
		JsonArray parts = new JsonArray();
		targetFinder.getParts().forEach(part -> parts.add(inJson(part)));
		return parts;
	}

	private JsonObject inJson(Part part)
	{
		JsonObject written = new JsonObject();
		if (part.getItem() > 0)
		{
			written.addProperty("kind", "item");
			written.addProperty("id", part.getItem());
			boolean isTaken = part.getPicture() != null && part.getPicture().isTaken();
			written.addProperty("form", isTaken ? "count" : menuMarks.isLeftClick(part) ? "filled" : "outlined");
			written.addProperty("count", part.getPicture() == null ? null : part.getPicture().getCount());
		}
		else if (part.isLine())
		{
			written.addProperty("kind", "line");
			written.addProperty("id", componentOf(part.getWidget()));
			written.addProperty("form", "text");
			written.addProperty("text", Text.removeTags(part.getWidget().getText()));
		}
		else
		{
			written.addProperty("kind", "component");
			written.addProperty("id", componentOf(part.getWidget()));
			written.addProperty("form", menuMarks.isLeftClick(part) ? "boxed and filled" : "boxed");
		}
		return written;
	}

	/** "149.0", and for one of a list's lines, which share it, "219.1[2]". */
	private static String componentOf(Widget widget)
	{
		String component = (widget.getId() >>> 16) + "." + (widget.getId() & 0xffff);
		return widget.getIndex() < 0 ? component : component + "[" + widget.getIndex() + "]";
	}
}
