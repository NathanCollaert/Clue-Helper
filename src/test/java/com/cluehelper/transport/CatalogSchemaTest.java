package com.cluehelper.transport;

import com.cluehelper.Tables;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class CatalogSchemaTest
{
	private static final Map<String, Class<?>> GAMEVAL = Map.of("item", ItemID.class, "object", ObjectID.class,
		"varbit", VarbitID.class, "varp", VarPlayerID.class, "npc", NpcID.class);
	private static final RequirementParser PARSER = new RequirementParser();
	private static final Pattern NAMED_ID = Pattern.compile("(\\w+):(\\d+)=(\\w+)");
	private static final Pattern ITEM_ID = Pattern.compile("(?<![A-Z_])(\\d+)=\\d+");
	private static final Pattern VAR_ID = Pattern.compile("(\\d+)\\s*[=<>&@]");
	private static final Pattern SPELLBOOK_CLAUSE = Pattern.compile("(^|;)\\s*4070\\s*=");
	private static final Pattern WHERE_ID = Pattern.compile("(object|npc):(\\d+)");
	private static final Set<String> BOOKS = Set.of("Standard", "Ancient", "Lunar", "Arceuus");
	private static final int MAX_COORD = (1 << 14) - 1;
	private static final int MIN_TELEPORT_ROWS = 700;
	private static final List<String> SCROLLS = Tables.keys("scrolls");

	@Test
	public void everyRowPassesTheSchema()
	{
		List<String> failures = new ArrayList<>();
		for (String file : CatalogLoader.TELEPORT_FILES)
		{
			for (CatalogLoader.TsvTable.Line line : CatalogLoader.read(file))
			{
				teleportRules(line, failures::add, file + ":" + line.getNumber() + " " + line.get(CatalogLoader.NAME) + ": ");
			}
		}
		for (CatalogLoader.TsvTable.Line line : CatalogLoader.read(CatalogLoader.SPELLBOOK_FILE))
		{
			sharedRules(line, failures::add, CatalogLoader.SPELLBOOK_FILE + ":" + line.getNumber() + " " + line.get(CatalogLoader.NAME) + ": ");
		}

		Catalog catalog = CatalogLoader.load();
		catalog.getTeleports().forEach(row -> partRules(row, failures::add, row.getName() + ": "));
		catalog.getSpellbookChanges().stream().filter(change -> isBlank(change.getText()) || isBlank(change.getPlace()))
			.forEach(change -> failures.add(change.getName() + ": no guide text or place"));

		assertEquals("", String.join("\n", failures));
		assertTrue(catalog.getTeleports().size() > MIN_TELEPORT_ROWS);
	}

	/** The baked parts the guide shows and clicks, so a row it can't name or find fails here rather than in the client. */
	private static void partRules(CatalogRow row, Failures fail, String at)
	{
		if (isBlank(row.getLabel()))
		{
			fail.add(at + "no guide label");
		}
		boolean named = row.getLine() == MenuLine.NEXUS ? row.getLineKey() != null && row.getLineName() != null
			: row.getLine() == MenuLine.QUETZAL ? row.getIcon() != null && row.getIcon().length == 2
			: row.getLine() != MenuLine.BOAT && row.getLine() != MenuLine.MINIGAME || row.getLineName() != null;
		if (!named)
		{
			fail.add(at + row.getLine() + " line without its name");
		}
		boolean clicked = row.getLine() != MenuLine.LABEL || !row.getClicks().isEmpty();
		if (row.isLocated() && clicked && row.getObjects().isEmpty() && row.getNpcs().isEmpty())
		{
			fail.add(at + "a menu to pick from, but no object or NPC to open it on");
		}
		boolean spell = row.getCategory() == Category.SPELL || row.getCategory() == Category.HOME;
		if (spell == (row.getSpell() == null))
		{
			fail.add(at + "spell name " + row.getSpell() + " on a " + row.getCategory() + " row");
		}
		long witnessSpends = row.getSpends().stream()
			.filter(spend -> spend.getKind() == Spend.Kind.RUNES || spend.getKind() == Spend.Kind.ITEM).count();
		if (witnessSpends > 1)
		{
			fail.add(at + "its items spent once for each of its " + witnessSpends + " runes and item spends");
		}
		if (row.getScroll() != null && !SCROLLS.contains(row.getScroll()))
		{
			fail.add(at + "scroll " + row.getScroll() + " isn't in the scrolls table");
		}
	}

	private static boolean isBlank(String text)
	{
		return text == null || text.isBlank();
	}

	private static void teleportRules(CatalogLoader.TsvTable.Line line, Failures fail, String at)
	{
		sharedRules(line, fail, at);
		Category category = CatalogLoader.category(line.get(CatalogLoader.CATEGORY));
		if (SPELLBOOK_CLAUSE.matcher(line.get(RequirementParser.VARBITS)).find())
		{
			fail.add(at + "4070 left in Varbits");
		}
		if (line.get(RequirementParser.CONSUMABLE).equals("T") && line.get(CatalogLoader.SPENDS).equals("none"))
		{
			fail.add(at + "consumable without Spends");
		}
		if (category != Category.FAIRY_RING && line.get(RequirementParser.WILDERNESS).isEmpty())
		{
			fail.add(at + "teleport without a Wilderness level");
		}
		boolean bookRow = category == Category.SPELL || category == Category.HOME;
		String book = line.get(RequirementParser.BOOK);
		if (bookRow ? !BOOKS.contains(book) : !book.equals("any"))
		{
			fail.add(at + "Book '" + book + "' for a " + category + " row");
		}
		validTile(line.get(CatalogLoader.ORIGIN), fail, at);
		validTile(line.get(CatalogLoader.DESTINATION), fail, at);
		if (line.get(CatalogLoader.ORIGIN).isEmpty() && line.get(CatalogLoader.DESTINATION).isEmpty())
		{
			fail.add(at + "neither origin nor destination");
		}
	}

	private static void sharedRules(CatalogLoader.TsvTable.Line line, Failures fail, String at)
	{
		PARSER.errors(line.getCells()).forEach(error -> fail.add(at + error));
		Map<String, Integer> named = new HashMap<>();
		Matcher m = NAMED_ID.matcher(line.get("Gameval"));
		while (m.find())
		{
			int id = Integer.parseInt(m.group(2));
			named.put(m.group(1) + ":" + id, id);
			Integer actual = gameval(m.group(1), m.group(3));
			if (actual == null || actual != id)
			{
				fail.add(at + m.group(0) + " but the gameval constant is " + actual);
			}
		}
		for (String ref : referencedIds(line))
		{
			if (!named.containsKey(ref))
			{
				fail.add(at + ref + " has no gameval name beside it");
			}
			if (ref.startsWith("item:") && AvailabilityEngine.UNCHARGED.contains(Integer.parseInt(ref.substring(5))))
			{
				fail.add(at + "uncharged " + ref);
			}
		}
		String members = line.get(RequirementParser.MEMBERS);
		if (!members.equals("Y") && !members.equals("N"))
		{
			fail.add(at + "Members '" + members + "'");
		}
		if (line.get(CatalogLoader.SPENDS).isEmpty() || line.get(CatalogLoader.DURATION).isEmpty()
			|| line.get(CatalogLoader.MENU_TICKS).isEmpty())
		{
			fail.add(at + "Spends, Duration or Menu ticks empty");
		}
	}

	private static List<String> referencedIds(CatalogLoader.TsvTable.Line line)
	{
		List<String> refs = new ArrayList<>();
		collect(ITEM_ID, line.get(RequirementParser.ITEMS), "item:", refs);
		collect(VAR_ID, line.get(RequirementParser.VARBITS), "varbit:", refs);
		collect(VAR_ID, line.optional(RequirementParser.VARPS), "varp:", refs);
		String menu = line.optional("menuOption menuTarget objectID");
		if (!menu.isEmpty())
		{
			String kind = line.optional(CatalogLoader.MENU).startsWith("npc ") ? "npc:" : "object:";
			for (String id : menu.substring(menu.lastIndexOf(' ') + 1).split("\\|"))
			{
				refs.add(kind + id);
			}
		}
		String house = line.optional(RequirementParser.HOUSE);
		if (house.startsWith("object:"))
		{
			for (String id : house.substring("object:".length()).split("\\|"))
			{
				refs.add("object:" + id);
			}
		}
		Matcher where = WHERE_ID.matcher(line.optional(CatalogLoader.WHERE));
		while (where.find())
		{
			refs.add(where.group(1) + ":" + where.group(2));
		}
		return refs;
	}

	private static void collect(Pattern pattern, String cell, String prefix, List<String> refs)
	{
		Matcher m = pattern.matcher(cell);
		while (m.find())
		{
			refs.add(prefix + m.group(1));
		}
	}

	private static Integer gameval(String kind, String name)
	{
		Class<?> constants = GAMEVAL.get(kind);
		try
		{
			Field field = constants.getField(name);
			field.setAccessible(true);
			return field.getInt(null);
		}
		catch (ReflectiveOperationException | NullPointerException e)
		{
			return null;
		}
	}

	private static void validTile(String cell, Failures fail, String at)
	{
		if (cell.isEmpty())
		{
			return;
		}
		try
		{
			WorldPoint tile = CatalogLoader.tile(cell);
			boolean valid = tile.getX() > 0 && tile.getX() <= MAX_COORD && tile.getY() > 0 && tile.getY() <= MAX_COORD
				&& tile.getPlane() >= 0 && tile.getPlane() <= 3;
			if (!valid)
			{
				fail.add(at + "tile out of range: " + cell);
			}
		}
		catch (RuntimeException e)
		{
			fail.add(at + e.getMessage());
		}
	}

	private interface Failures
	{
		void add(String failure);
	}
}
