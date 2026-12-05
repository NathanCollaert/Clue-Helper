package com.cluehelper.transport;

import com.cluehelper.player.*;
import com.cluehelper.route.WalkLoader;
import com.cluehelper.step.StepIndex;
import com.cluehelper.step.StepLoader;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.regex.*;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;

/**
 * Reads the catalog's source tables, written by Clue-Helper-Tools/tools/catalog/seed.py, for {@link DataBake} and the
 * schema checks. A requirement that doesn't parse stays on its row as an error; a malformed tile or number fails the
 * whole load.
 */
public final class CatalogLoader
{
	static final List<String> TELEPORT_FILES = List.of("spells.tsv", "home_teleports.tsv", "minigames.tsv", "items.tsv",
		"fairy_rings.tsv", "poh.tsv", "spirit_trees.tsv", "quetzals.tsv", "rides.tsv", "sailing.tsv");
	static final String SPELLBOOK_FILE = "spellbooks.tsv";
	private static final String ITEM_NAMES = "item-names.tsv";
	/** A spend's var for the kinds without one. */
	private static final int NO_VAR = -1;

	static final String CATEGORY = "Category";
	static final String NAME = "Display info";
	static final String ORIGIN = "Origin";
	static final String DESTINATION = "Destination";
	private static final String CODE = "Code";
	static final String DURATION = "Duration";
	static final String MENU_TICKS = "Menu ticks";
	static final String SPENDS = "Spends";
	private static final String KIND = "Kind";
	static final String WHERE = "Where";
	private static final String TO = "To";
	static final String MENU = "Menu";
	static final String OBJECT = "menuOption menuTarget objectID";

	private static final String ANY = "any";
	private static final String ANYWHERE = "anywhere";
	private static final String IN_HOUSE = "poh";
	private static final String TEMPORARY = "temporary";
	private static final String TOGGLE = "toggle ";
	private static final Pattern WHERE_OBJECT = Pattern.compile("object:(\\d+)");
	private static final String NO_SPEND = "none";
	private static final Set<Integer> FAIRY_RING_STAVES = Set.of(ItemID.DRAMEN_STAFF, ItemID.LUNAR_MOONCLAN_LIMINAL_STAFF);
	private static final VarCheck LUMBRIDGE_ELITE_DONE =
		new VarCheck(VarCheck.Kind.VARBIT, VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE, VarCheck.Op.EQUAL, 1);

	private CatalogLoader()
	{
	}

	public static Catalog load()
	{
		RequirementParser parser = new RequirementParser();
		List<CatalogRow> teleports = new ArrayList<>();
		for (String file : TELEPORT_FILES)
		{
			for (TsvTable.Line line : read(file))
			{
				teleports.add(at(file, line, () -> teleport(line, parser)));
			}
		}
		List<SpellbookChange> changes = new ArrayList<>();
		for (TsvTable.Line line : read(SPELLBOOK_FILE))
		{
			changes.add(at(SPELLBOOK_FILE, line, () -> spellbookChange(line, parser)));
		}
		Set<Integer> varbits = new TreeSet<>();
		Set<Integer> varps = new TreeSet<>();
		for (CatalogRow row : teleports)
		{
			Requirements req = row.getRequirements();
			req.getVars().forEach(check -> (check.getKind() == VarCheck.Kind.VARBIT ? varbits : varps).add(check.getId()));
			req.getItems().stream().filter(clause -> clause.getWaivedBy() != null)
				.forEach(clause -> varbits.add(clause.getWaivedBy().getId()));
		}
		List<Requirements> rowRequirements = teleports.stream().map(CatalogRow::getRequirements).collect(Collectors.toList());
		List<Requirements> changeRequirements = changes.stream().map(SpellbookChange::getRequirements).collect(Collectors.toList());
		List<Requirements> gates = gates();
		Set<Integer> named = itemIds(rowRequirements);
		named.addAll(itemIds(gates));
		Set<Integer> items = new TreeSet<>(named);
		items.addAll(itemIds(changeRequirements));
		return new Catalog(RowParts.withSingleLandings(teleports), List.copyOf(changes), items, itemNames(named), varbits, varps,
			housePieces(teleports, changes), rowsPerItem(teleports), levelSteps(rowRequirements, changeRequirements, gates));
	}

	/** Every level tested anywhere, so a route report can snap the player's levels down to them without changing a plan. */
	private static Map<String, List<Integer>> levelSteps(List<Requirements> rows, List<Requirements> changes, List<Requirements> gates)
	{
		Map<String, Set<Integer>> steps = new TreeMap<>();
		Stream.of(rows, changes, gates).flatMap(List::stream).flatMap(req -> req.getLevels().stream()).forEach(need ->
			steps.computeIfAbsent(need.getSkill() != null ? need.getSkill().name() : need.getAggregate().name(), name -> new TreeSet<>())
				.add(need.getLevel()));
		stepLevels().forEach(level -> steps.computeIfAbsent(level.getSkill().name(), name -> new TreeSet<>()).add(level.getLevel()));
		Map<String, List<Integer>> sorted = new TreeMap<>();
		steps.forEach((name, levels) -> sorted.put(name, List.copyOf(levels)));
		return sorted;
	}

	private static Stream<StepIndex.Level> stepLevels()
	{
		try
		{
			return StepLoader.load().getSteps().values().stream()
				.flatMap(entry -> Stream.concat(entry.getLevels().stream(), entry.getOptionalFrom().values().stream().flatMap(List::stream)));
		}
		catch (IOException e)
		{
			throw new IllegalStateException("can't read the step data's levels", e);
		}
	}

	private static Map<Integer, Integer> rowsPerItem(List<CatalogRow> teleports)
	{
		Map<Integer, Integer> rows = new TreeMap<>();
		for (CatalogRow row : teleports)
		{
			row.getRequirements().getItems().forEach(clause -> clause.getBranches().forEach(branch ->
				branch.getIds().forEach(id -> rows.merge(id, 1, Integer::sum))));
		}
		return rows;
	}

	/** The nexus, every piece of furniture a row needs, and the in-house spellbook altars. */
	private static Set<Integer> housePieces(List<CatalogRow> teleports, List<SpellbookChange> changes)
	{
		Set<Integer> ids = new TreeSet<>(HouseState.NEXUS_OBJECTS);
		for (CatalogRow row : teleports)
		{
			HouseNeed need = row.getRequirements().getHouse();
			if (need != null && need.getKind() == HouseNeed.Kind.FURNITURE)
			{
				ids.addAll(need.getIds());
			}
		}
		for (SpellbookChange change : changes)
		{
			if (change.isInHouse() && change.getObjectId() != SpellbookChange.NO_ID)
			{
				ids.add(change.getObjectId());
			}
		}
		return ids;
	}

	private static Set<Integer> itemIds(List<Requirements> requirements)
	{
		return requirements.stream().flatMap(req -> req.getItems().stream()).flatMap(clause -> clause.getBranches().stream())
			.flatMap(branch -> branch.getIds().stream()).collect(Collectors.toCollection(TreeSet::new));
	}

	private static List<Requirements> gates()
	{
		try
		{
			return WalkLoader.gates();
		}
		catch (IOException e)
		{
			throw new IllegalStateException("can't read the walk gates", e);
		}
	}

	/** From the names Clue-Helper-Tools/tools/catalog/item_names.py takes from a cache dump. */
	private static Map<Integer, String> itemNames(Set<Integer> ids)
	{
		Map<Integer, String> all = new HashMap<>();
		read(ITEM_NAMES).forEach(line -> all.put(Integer.parseInt(line.get("id")), line.get("name")));
		List<Integer> missing = ids.stream().filter(id -> !all.containsKey(id)).collect(Collectors.toList());
		if (!missing.isEmpty())
		{
			throw new IllegalStateException(ITEM_NAMES + " has no name for " + missing + ": run Clue-Helper-Tools/tools/catalog/item_names.py");
		}
		Map<Integer, String> names = new TreeMap<>();
		ids.forEach(id -> names.put(id, all.get(id)));
		return names;
	}

	static List<TsvTable.Line> read(String file)
	{
		try (InputStream in = CatalogLoader.class.getResourceAsStream(file))
		{
			if (in == null)
			{
				throw new IllegalStateException(file + " is missing");
			}
			return TsvTable.read(in);
		}
		catch (IOException e)
		{
			throw new IllegalStateException("can't read " + file, e);
		}
	}

	static Category category(String cell)
	{
		return Category.valueOf(cell.trim().toUpperCase(Locale.ROOT).replace(' ', '_'));
	}

	private static CatalogRow teleport(TsvTable.Line line, RequirementParser parser)
	{
		String code = line.get(CODE);
		String menu = line.get(MENU);
		CatalogRow row = CatalogRow.builder()
			.name(line.get(NAME))
			.category(category(line.get(CATEGORY)))
			.origin(tile(line.get(ORIGIN)))
			.destination(tile(line.get(DESTINATION)))
			.code(code.isEmpty() ? null : code)
			.duration(Integer.parseInt(line.get(DURATION)))
			.menuTicks(Integer.parseInt(line.get(MENU_TICKS)))
			.spends(spends(line.get(SPENDS)))
			.requirements(wornOnly(parser.parse(line.getCells())))
			.objectId(objectIds(line.get(OBJECT)).stream().findFirst().orElse(-1))
			.objects(Set.copyOf(objectIds(line.get(OBJECT))))
			.build();
		return RowParts.of(row, menu.isEmpty() ? null : menu);
	}

	private static SpellbookChange spellbookChange(TsvTable.Line line, RequirementParser parser)
	{
		String where = line.get(WHERE);
		SpellbookChange.SpellbookChangeBuilder change = SpellbookChange.builder()
			.name(line.get(NAME))
			.temporary(TEMPORARY.equals(line.get(KIND)))
			.inHouse(where.startsWith(IN_HOUSE))
			.toggles(line.get(TO).startsWith(TOGGLE) ? book(line.get(TO).substring(TOGGLE.length())) : null)
			.duration(Integer.parseInt(line.get(DURATION)))
			.menuTicks(Integer.parseInt(line.get(MENU_TICKS)))
			.spends(spends(line.get(SPENDS)))
			.requirements(parser.parse(line.getCells()));
		if (!where.equals(ANYWHERE) && !where.startsWith(IN_HOUSE))
		{
			change.tile(tile(where.replaceAll("\\s*[a-z]+:\\d+", "")));
		}
		Matcher ref = WHERE_OBJECT.matcher(where);
		while (ref.find())
		{
			change.objectId(Integer.parseInt(ref.group(1)));
		}
		SpellbookChange built = change.build();
		if (built.isInHouse() && built.getObjectId() != SpellbookChange.NO_ID)
		{
			HouseNeed piece = new HouseNeed(HouseNeed.Kind.FURNITURE, List.of(built.getObjectId()));
			built = built.toBuilder().requirements(built.getRequirements().toBuilder().house(piece).build()).build();
		}
		return RowParts.of(built);
	}

	static List<Spend> spends(String cell)
	{
		List<Spend> spends = new ArrayList<>();
		for (String clause : RequirementParser.clauses(cell))
		{
			if (clause.equals(NO_SPEND))
			{
				continue;
			}
			String[] parts = clause.split(":", 2);
			Spend.Kind kind = Spend.Kind.valueOf(parts[0].toUpperCase(Locale.ROOT).replace('-', '_'));
			spends.add(new Spend(kind, parts.length == 2 ? Integer.parseInt(parts[1]) : NO_VAR));
		}
		return List.copyOf(spends);
	}

	/**
	 * A fairy-ring staff clause counts only when wielded, and not at all once the Lumbridge elite diary is done. A
	 * ghostspeak clause counts only when worn: the ghost captain talks only to a player wearing one.
	 */
	static Requirements wornOnly(Requirements requirements)
	{
		List<ItemClause> clauses = new ArrayList<>();
		for (ItemClause clause : requirements.getItems())
		{
			clauses.add(hasAny(clause, FAIRY_RING_STAVES) ? new ItemClause(clause.getBranches(), true, LUMBRIDGE_ELITE_DONE)
				: hasAny(clause, Set.of(ItemID.AMULET_OF_GHOSTSPEAK)) ? new ItemClause(clause.getBranches(), true, null) : clause);
		}
		return requirements.toBuilder().items(List.copyOf(clauses)).build();
	}

	private static boolean hasAny(ItemClause clause, Set<Integer> ids)
	{
		return clause.getBranches().stream().anyMatch(branch -> branch.getIds().stream().anyMatch(ids::contains));
	}

	/** The last word of "Travel Spirit tree 26261"; -1 for an empty cell. */
	/** The cell's last word: one id, or several joined by '|' for an object with more than one id (the house's exit portal). */
	private static List<Integer> objectIds(String cell)
	{
		return cell.isEmpty() ? List.of() : Arrays.stream(cell.substring(cell.lastIndexOf(' ') + 1).split("\\|"))
			.map(Integer::valueOf).collect(Collectors.toUnmodifiableList());
	}

	private static Book book(String cell)
	{
		return cell.isEmpty() || cell.equals(ANY) ? null : Book.valueOf(cell.trim().toUpperCase(Locale.ROOT));
	}

	static WorldPoint tile(String cell)
	{
		if (cell.isEmpty())
		{
			return null;
		}
		String[] xyz = cell.trim().split("\\s+");
		if (xyz.length != 3)
		{
			throw new IllegalArgumentException("not a tile: '" + cell + "'");
		}
		return new WorldPoint(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]));
	}

	private static <T> T at(String file, TsvTable.Line line, Supplier<T> parse)
	{
		try
		{
			return parse.get();
		}
		catch (RuntimeException e)
		{
			throw new IllegalStateException(file + ":" + line.getNumber() + ": " + e.getMessage(), e);
		}
	}

	static final class TsvTable
	{
		private static final String COMMENT = "#";

		private TsvTable()
		{
		}

		static List<Line> read(InputStream in) throws IOException
		{
			List<Line> lines = new ArrayList<>();
			try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)))
			{
				String[] header = null;
				String text;
				int number = 0;
				while ((text = reader.readLine()) != null)
				{
					number++;
					if (text.startsWith(COMMENT) || text.trim().isEmpty())
					{
						continue;
					}
					String[] values = text.split("\t", -1);
					if (header == null)
					{
						header = values;
						continue;
					}
					Map<String, String> cells = new HashMap<>();
					for (int i = 0; i < header.length; i++)
					{
						cells.put(header[i], i < values.length ? values[i].trim() : "");
					}
					lines.add(new Line(number, Collections.unmodifiableMap(cells)));
				}
			}
			return lines;
		}

		@Value
		static class Line
		{
			int number;
			Map<String, String> cells;

			/** A column the table lacks fails: a renamed column would otherwise read as empty in every row. */
			String get(String column)
			{
				String cell = cells.get(column);
				if (cell == null)
				{
					throw new IllegalArgumentException("no column " + column + " in the table's header " + cells.keySet());
				}
				return cell;
			}

			/** For code shared by the teleport and spellbook tables: a column only the other table has reads as empty. */
			String optional(String column)
			{
				return cells.getOrDefault(column, "");
			}
		}
	}
}
