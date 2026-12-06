package com.cluehelper.route;

import com.cluehelper.transport.*;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;
import net.runelite.http.api.RuneLiteAPI;

/**
 * Parses the walk generator's tables ({@code src/test/resources/com/cluehelper/route/walk}) into what
 * {@link WalkTable#load} reads: {@code walk.json}, by the table's field names, and {@code columns.bin}, its int columns
 * in the order the table reads them. {@code DataBake} writes them; {@code BakedDataTest} fails while they are stale.
 */
public final class WalkLoader
{
	public static final Path JSON = Paths.get("src/main/resources/com/cluehelper/route/walk", WalkTable.JSON);
	public static final Path COLUMNS = Paths.get("src/main/resources/com/cluehelper/route/walk", WalkTable.COLUMNS);
	private static final Path SOURCES = Paths.get("src/test/resources/com/cluehelper/route/walk");
	private static final Path STEP_SOURCES = Paths.get("src/test/resources/com/cluehelper/step/steps");
	private static final List<String> GATE_COLUMNS = List.of(RequirementParser.SKILLS, RequirementParser.QUESTS,
		RequirementParser.VARBITS, RequirementParser.VARPS, RequirementParser.ITEMS);
	private static final int FIRST_GATE_COLUMN = 1;
	private static final List<String> BANK_COLUMNS = List.of(RequirementParser.MEMBERS, RequirementParser.SKILLS,
		RequirementParser.QUESTS, RequirementParser.VARBITS, RequirementParser.VARPS, RequirementParser.ITEMS);
	private static final int FIRST_BANK_COLUMN = 2;
	/** The option of the webs' rows: their gate is the one {@link SceneDoors} opens webs by. */
	private static final String SLASH = "Slash";
	private static final String TALK_TO = "Talk to";
	/** Deep enough to reach level 0 from the Wilderness' north edge, around what is in the way. */
	private static final int EXIT_WALK_LIMIT = 700;
	private static final List<OriginClass> EXIT_LINES = List.of(OriginClass.WILD0, OriginClass.WILD20, OriginClass.WILD30);

	private final RequirementParser parser = new RequirementParser();
	private final boolean walksExits;
	private WorldPoint[] tiles;
	private WorldPoint[] placed;
	private final Map<WorldPoint, Integer> byTile = new HashMap<>();
	private int[][] gateSets;
	private int[] entryStart;
	private int[] entryTo;
	private int[] entryFull;
	private int[] entryGateSet;
	private int[] entryOpen;
	private int[] entryAlternative;
	private int[] entryAlternativeGateSet;
	private int[] entryExit;
	private int[] reverseStart;
	private int[] reverseEntry;
	private int[] entryFrom;
	private int[] rowOrigin;
	private int[] rowDest;
	private int[] rowCost;
	private int[] rowGate;

	@Value
	public static class Baked
	{
		Map<String, Object> json;
		Map<String, int[]> columnsByField;

		/** Uncompressed: each column its length, then its values, as big-endian ints. */
		public byte[] getColumns() throws IOException
		{
			return columns(columnsByField.values());
		}
	}

	private WalkLoader(boolean walksExits)
	{
		this.walksExits = walksExits;
	}

	/** The exit walks as baked last: walking them again needs more memory than the tests have. */
	public static Baked load() throws IOException
	{
		return new WalkLoader(false).bake();
	}

	/** With {@link WalkTable#exitWalks} walked again, for {@code DataBake}. */
	public static Baked loadWalkingExits() throws IOException
	{
		return new WalkLoader(true).bake();
	}

	/** The walk gates, parsed as the bake parses them. */
	public static List<Requirements> gates() throws IOException
	{
		WalkLoader loader = new WalkLoader(false);
		return loader.requirements(rows(Table.GATES), FIRST_GATE_COLUMN, GATE_COLUMNS);
	}

	/** What the gates' and the banks' requirement cells hold that can't be read. */
	public static List<String> requirementErrors() throws IOException
	{
		RequirementParser parser = new RequirementParser();
		List<Map<String, String>> cells = new ArrayList<>(cellsByKey(rows(Table.GATES), FIRST_GATE_COLUMN, GATE_COLUMNS));
		cells.addAll(cellsByKey(rows(Table.BANKS), FIRST_BANK_COLUMN, BANK_COLUMNS));
		return cells.stream().flatMap(row -> parser.errors(row).stream()).collect(Collectors.toList());
	}

	private Baked bake() throws IOException
	{
		readNodes(rows(Table.NODES));
		readTable(new Varints(Files.readAllBytes(SOURCES.resolve("table.bin"))));
		readRows(new Varints(Files.readAllBytes(SOURCES.resolve("rows.bin"))));
		indexReverse();
		List<Requirements> gates = requirements(rows(Table.GATES), FIRST_GATE_COLUMN, GATE_COLUMNS);
		Map<Long, Exit> exits = exits(rows(Table.EXITS));
		Map<Long, List<Exit>> rowObjects = rowObjects(rows(Table.ROW_OBJECTS));
		Map<Integer, List<Bank>> banks = banks(rows(Table.BANKS));
		List<Requirements> watchedRequirements = new ArrayList<>(gates);
		banks.values().forEach(atNode -> atNode.forEach(bank -> watchedRequirements.add(bank.getRequirements())));

		Map<String, Object> json = new LinkedHashMap<>();
		json.put("tiles", tiles);
		json.put("placed", placed);
		json.put("gateSets", gateSets);
		json.put("gates", gates);
		json.put("banks", banks);
		json.put("rowsByOrigin", rowsByOrigin());
		Map<Integer, Exit> exitsByRow = exitsByRow(exits);
		json.put("rowIsExit", rowIsExit(exitsByRow));
		json.put("exits", exitsByRow);
		json.put("rowObjects", rowObjects);
		json.put("rowObjectsAt", rowObjectsAt(rowObjects));
		json.put("slashGate", slashGate(rowObjects));
		Map<VarCheck.Kind, Set<Integer>> watched = watchedVars(watchedRequirements);
		watched.get(VarCheck.Kind.VARBIT).addAll(stepNeedVars("varbit"));
		watched.get(VarCheck.Kind.VARP).addAll(stepNeedVars("varp"));
		json.put("watchedVarbits", watched.get(VarCheck.Kind.VARBIT));
		json.put("watchedVarps", watched.get(VarCheck.Kind.VARP));
		json.put("exitWalks", walksExits ? exitWalks(searchable(json)) : bakedExitWalks());
		return new Baked(json, columnsByField());
	}

	private static JsonElement bakedExitWalks() throws IOException
	{
		return new Gson().fromJson(Files.readString(JSON, StandardCharsets.UTF_8), JsonObject.class).get("exitWalks");
	}

	/** The table as {@link WalkTable#load} would read it from what is baked so far, for the plugin's own walk search. */
	private WalkTable searchable(Map<String, Object> json)
	{
		WalkTable table = RuneLiteAPI.GSON.fromJson(RuneLiteAPI.GSON.toJsonTree(json), WalkTable.class);
		try
		{
			for (Map.Entry<String, int[]> column : columnsByField().entrySet())
			{
				WalkTable.class.getDeclaredField(column.getKey()).set(table, column.getValue());
			}
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("the walk table's int columns no longer match its fields", e);
		}
		for (int node = 0; node < tiles.length; node++)
		{
			table.byTile.putIfAbsent(tiles[node], node);
		}
		return table;
	}

	/** {@link WalkTable#exitWalks}: the plugin's own walk from each surface Wilderness node, every gate passing. */
	private Map<Integer, int[]> exitWalks(WalkTable table) throws IOException
	{
		Ground ground = Ground.world(WorldMap.load(), null, table, row -> true);
		NoTeleportAreas noTeleport = NoTeleportAreas.load();
		Map<Integer, int[]> walks = new TreeMap<>();
		for (int node = 0; node < tiles.length; node++)
		{
			WorldPoint tile = tiles[node];
			if (tile == null || !OriginClass.of(tile, noTeleport).isWilderness() || tile.getY() > LabelSearch.SURFACE_WILDERNESS_MAX_Y)
			{
				continue;
			}
			WalkCosts walk = WalkCosts.from(ground, placed[node] != null ? placed[node] : tile, EXIT_WALK_LIMIT);
			int[] costs = new int[EXIT_LINES.size()];
			for (OriginClass line : EXIT_LINES)
			{
				costs[line.ordinal()] = walk.costToExitLine(tile, line.getExitY());
			}
			walks.put(node, costs);
		}
		return walks;
	}

	/** In the order {@link WalkTable#load} reads them, by the name of the table's field each one fills. */
	private Map<String, int[]> columnsByField()
	{
		Map<String, int[]> columns = new LinkedHashMap<>();
		columns.put("entryStart", entryStart);
		columns.put("entryTo", entryTo);
		columns.put("entryFull", entryFull);
		columns.put("entryGateSet", entryGateSet);
		columns.put("entryOpen", entryOpen);
		columns.put("entryAlternative", entryAlternative);
		columns.put("entryAlternativeGateSet", entryAlternativeGateSet);
		columns.put("entryExit", entryExit);
		columns.put("reverseStart", reverseStart);
		columns.put("reverseEntry", reverseEntry);
		columns.put("entryFrom", entryFrom);
		columns.put("rowOrigin", rowOrigin);
		columns.put("rowDest", rowDest);
		columns.put("rowCost", rowCost);
		columns.put("rowGate", rowGate);
		return columns;
	}

	private static byte[] columns(Collection<int[]> columns) throws IOException
	{
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(bytes))
		{
			for (int[] column : columns)
			{
				out.writeInt(column.length);
				for (int value : column)
				{
					out.writeInt(value);
				}
			}
		}
		return bytes.toByteArray();
	}

	private void readNodes(List<String[]> rows)
	{
		int count = rows.size();
		tiles = new WorldPoint[count];
		placed = new WorldPoint[count];
		for (String[] c : rows)
		{
			int id = Integer.parseInt(c[0]);
			tiles[id] = new WorldPoint(Integer.parseInt(c[1]), Integer.parseInt(c[2]), Integer.parseInt(c[3]));
			placed[id] = c[4].isEmpty() ? null : new WorldPoint(Integer.parseInt(c[4]), Integer.parseInt(c[5]), Integer.parseInt(c[6]));
			byTile.putIfAbsent(tiles[id], id);
		}
	}

	private void readTable(Varints in)
	{
		int nodes = in.next();
		if (nodes != tiles.length)
		{
			throw new IllegalStateException("table.bin has " + nodes + " nodes, nodes.tsv " + tiles.length);
		}
		gateSets = new int[in.next()][];
		for (int s = 0; s < gateSets.length; s++)
		{
			gateSets[s] = new int[in.next()];
			for (int g = 0; g < gateSets[s].length; g++)
			{
				gateSets[s][g] = in.next();
			}
		}
		IntList to = new IntList(), full = new IntList(), set = new IntList(), open = new IntList();
		IntList alternative = new IntList(), alternativeSet = new IntList();
		entryStart = new int[nodes + 1];
		for (int node = 0; node < nodes; node++)
		{
			entryStart[node] = to.size;
			int count = in.next();
			int previous = 0;
			for (int i = 0; i < count; i++)
			{
				previous += in.next();
				to.add(previous);
				int fullCost = in.next();
				full.add(fullCost);
				int gateSet = in.next();
				set.add(gateSet);
				open.add(gateSet == 0 ? WalkTable.NO_PATH : in.next() - 1);
				int alternativeGateSet = gateSet == 0 ? 0 : in.next();
				alternativeSet.add(alternativeGateSet);
				alternative.add(alternativeGateSet == 0 ? WalkTable.NO_PATH : fullCost + in.next());
			}
		}
		entryStart[nodes] = to.size;
		entryTo = to.toArray();
		entryFull = full.toArray();
		entryGateSet = set.toArray();
		entryOpen = open.toArray();
		entryAlternative = alternative.toArray();
		entryAlternativeGateSet = alternativeSet.toArray();
		entryExit = new int[entryTo.length];
		Arrays.fill(entryExit, -1);
		for (int node = 0; node < nodes; node++)
		{
			for (int exits = in.next(); exits > 0; exits--)
			{
				int row = in.next();
				int position = 0;
				for (int crossing = in.next(); crossing > 0; crossing--)
				{
					position += in.next();
					entryExit[entryStart[node] + position] = row;
				}
			}
		}
	}

	private void readRows(Varints in)
	{
		int count = in.next();
		rowOrigin = new int[count];
		rowDest = new int[count];
		rowCost = new int[count];
		rowGate = new int[count];
		for (int i = 0; i < count; i++)
		{
			rowOrigin[i] = in.next();
			rowDest[i] = in.next();
			rowCost[i] = in.next();
			rowGate[i] = in.next();
		}
	}

	private void indexReverse()
	{
		int nodes = tiles.length;
		entryFrom = new int[entryTo.length];
		reverseStart = new int[nodes + 1];
		for (int node = 0; node < nodes; node++)
		{
			for (int e = entryStart[node]; e < entryStart[node + 1]; e++)
			{
				entryFrom[e] = node;
				reverseStart[entryTo[e] + 1]++;
			}
		}
		for (int node = 0; node < nodes; node++)
		{
			reverseStart[node + 1] += reverseStart[node];
		}
		reverseEntry = new int[entryTo.length];
		int[] fill = Arrays.copyOf(reverseStart, nodes);
		for (int e = 0; e < entryTo.length; e++)
		{
			reverseEntry[fill[entryTo[e]]++] = e;
		}
	}

	private Map<Integer, int[]> rowsByOrigin()
	{
		Map<Integer, IntList> byOrigin = new TreeMap<>();
		for (int row = 0; row < rowOrigin.length; row++)
		{
			byOrigin.computeIfAbsent(rowOrigin[row], tile -> new IntList()).add(row);
		}
		Map<Integer, int[]> rows = new TreeMap<>();
		byOrigin.forEach((tile, list) -> rows.put(tile, list.toArray()));
		return rows;
	}

	private Map<Integer, Exit> exitsByRow(Map<Long, Exit> exits)
	{
		Map<Integer, Exit> byRow = new TreeMap<>();
		for (int row = 0; row < rowOrigin.length; row++)
		{
			Exit exit = exits.get(WalkTable.exitKey(rowOrigin[row], rowDest[row]));
			if (exit != null)
			{
				byRow.put(row, exit);
			}
		}
		return byRow;
	}

	private boolean[] rowIsExit(Map<Integer, Exit> exitsByRow)
	{
		boolean[] isExit = new boolean[rowOrigin.length];
		exitsByRow.keySet().forEach(row -> isExit[row] = true);
		return isExit;
	}

	private Map<Integer, List<Bank>> banks(List<String[]> rows)
	{
		List<Requirements> requirements = requirements(rows, FIRST_BANK_COLUMN, BANK_COLUMNS);
		Map<Integer, List<Bank>> byNode = new TreeMap<>();
		for (int i = 0; i < rows.size(); i++)
		{
			String[] c = rows.get(i);
			Integer node = byTile.get(parseTile(c[0]));
			if (node == null)
			{
				throw new IllegalStateException("banks.tsv: no node at " + c[0]);
			}
			byNode.computeIfAbsent(node, n -> new ArrayList<>()).add(new Bank(c[1], requirements.get(i)));
		}
		return byNode;
	}

	/** The first row's action stays the exit's; a later row's object is another form of it. */
	private static Map<Long, Exit> exits(List<String[]> rows)
	{
		Map<Long, Exit> byRow = new TreeMap<>();
		for (String[] c : rows)
		{
			Exit row = rowAction(c, Set.of());
			byRow.merge(key(row), row, (first, later) ->
			{
				if (later.getObjectId() < 0 || later.getObjectId() == first.getObjectId())
				{
					return first;
				}
				Set<Integer> forms = new TreeSet<>(first.getOtherForms());
				forms.add(later.getObjectId());
				return new Exit(first.getOrigin(), first.getDestination(), first.getOption(), first.getTarget(), first.getText(),
					first.getObjectId(), forms, first.getChat(), first.getClosed());
			});
		}
		return byRow;
	}

	private static Map<Long, List<Exit>> rowObjects(List<String[]> rows)
	{
		Map<Long, List<Exit>> byTiles = new TreeMap<>();
		for (String[] c : rows)
		{
			Exit row = rowAction(c, Set.of());
			byTiles.computeIfAbsent(key(row), key -> new ArrayList<>()).add(row);
		}
		return byTiles;
	}

	private static Map<Integer, Set<Integer>> rowObjectsAt(Map<Long, List<Exit>> rowObjects)
	{
		Map<Integer, Set<Integer>> at = new TreeMap<>();
		rowObjects.values().forEach(sameTiles -> sameTiles.forEach(row ->
			at.computeIfAbsent(WalkTable.pack(row.getOrigin()), tile -> new TreeSet<>()).add(row.getObjectId())));
		return at;
	}

	private int slashGate(Map<Long, List<Exit>> rowObjects)
	{
		Set<Integer> gates = new TreeSet<>();
		for (int row = 0; row < rowOrigin.length; row++)
		{
			boolean web = rowObjects.getOrDefault(WalkTable.exitKey(rowOrigin[row], rowDest[row]), List.of()).stream()
				.anyMatch(object -> SLASH.equals(object.getOption()));
			if (web)
			{
				gates.add(rowGate[row]);
			}
		}
		if (gates.size() != 1 || gates.contains(0))
		{
			throw new IllegalStateException("the webs' rows should share one gate, not " + gates);
		}
		return gates.iterator().next();
	}

	/** Every var a gate reads, directly or as an item clause's var branch, by kind. */
	/**
	 * The varbits or varps ({@code kind}) a step's needs read (an unlocked emote, a quest's stage). The plugin reads
	 * only the vars it watches, and it watches this table's from the start, so a step need's var is listed here too.
	 */
	private static Set<Integer> stepNeedVars(String kind) throws IOException
	{
		Set<Integer> vars = new TreeSet<>();
		try (DirectoryStream<Path> files = Files.newDirectoryStream(STEP_SOURCES, "*.json"))
		{
			for (Path file : files)
			{
				JsonObject steps = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), JsonObject.class).getAsJsonObject("steps");
				for (Map.Entry<String, JsonElement> step : steps.entrySet())
				{
					JsonElement needs = step.getValue().getAsJsonObject().get("needs");
					for (JsonElement need : needs == null ? new JsonArray() : needs.getAsJsonArray())
					{
						JsonElement var = need.getAsJsonObject().get(kind);
						if (var != null)
						{
							vars.add(var.getAsInt());
						}
					}
				}
			}
		}
		return vars;
	}

	private static Map<VarCheck.Kind, Set<Integer>> watchedVars(List<Requirements> requirements)
	{
		Map<VarCheck.Kind, Set<Integer>> watched = new EnumMap<>(VarCheck.Kind.class);
		for (VarCheck.Kind kind : VarCheck.Kind.values())
		{
			watched.put(kind, new TreeSet<>());
		}
		for (Requirements gate : requirements)
		{
			List<VarCheck> checks = new ArrayList<>(gate.getVars());
			gate.getItems().forEach(clause -> clause.getBranches().stream().filter(ItemClause.Branch::isVar)
				.forEach(branch -> checks.add(branch.getVar())));
			checks.forEach(check -> watched.get(check.getKind()).add(check.getId()));
		}
		return watched;
	}

	private static long key(Exit row)
	{
		return WalkTable.exitKey(WalkTable.pack(row.getOrigin()), WalkTable.pack(row.getDestination()));
	}

	private static Exit rowAction(String[] c, Set<Integer> otherForms)
	{
		int objectId = c[4].isEmpty() ? -1 : Integer.parseInt(c[4]);
		int closed = c.length > 6 && !c[6].isEmpty() ? Integer.parseInt(c[6]) : -1;
		return new Exit(parseTile(c[0]), parseTile(c[1]), c[2], c[3], exitText(c[2], c[3]), objectId, otherForms, c.length > 5 ? c[5] : "",
			closed);
	}

	/** The guide's line for a row's option and its object or NPC name, which is empty when unknown. */
	private static String exitText(String menuOption, String targetName)
	{
		String target = targetName.isEmpty() ? "exit" : targetName.toLowerCase();
		String option = menuOption.replace('-', ' ');
		if (option.equals(TALK_TO) && !targetName.isEmpty())
		{
			return TALK_TO + " " + targetName;
		}
		return option.isEmpty() ? "Take the " + target : option + (option.equals("Travel") ? " with the " : " the ") + target;
	}

	private static WorldPoint parseTile(String cell)
	{
		String[] parts = cell.split(" ");
		return new WorldPoint(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
	}

	/** The requirement columns from {@code first} on, one per key; a short row leaves the rest empty. */
	private List<Requirements> requirements(List<String[]> rows, int first, List<String> keys)
	{
		return cellsByKey(rows, first, keys).stream().map(parser::parse).collect(Collectors.toList());
	}

	private static List<Map<String, String>> cellsByKey(List<String[]> rows, int first, List<String> keys)
	{
		List<Map<String, String>> byKey = new ArrayList<>();
		for (String[] cells : rows)
		{
			Map<String, String> row = new HashMap<>();
			for (int i = 0; i < keys.size(); i++)
			{
				row.put(keys.get(i), first + i < cells.length ? cells[first + i] : "");
			}
			byKey.add(row);
		}
		return byKey;
	}

	/** The tab-separated rows after the header; blank and # lines left out. */
	private static List<String[]> rows(Table table) throws IOException
	{
		List<String[]> rows = new ArrayList<>();
		boolean header = true;
		for (String line : Files.readAllLines(SOURCES.resolve(table.file), StandardCharsets.UTF_8))
		{
			if (line.isEmpty() || line.startsWith("#"))
			{
				continue;
			}
			if (header)
			{
				table.checkHeader(line);
				header = false;
				continue;
			}
			rows.add(line.split("\t", -1));
		}
		return rows;
	}

	/** The generated tables, each with the header its generator writes: the loader reads their cells by position. */
	private enum Table
	{
		GATES("gates.tsv", "id", RequirementParser.SKILLS, RequirementParser.QUESTS, RequirementParser.VARBITS,
			RequirementParser.VARPS, RequirementParser.ITEMS),
		BANKS("banks.tsv", "Tile", "Name", RequirementParser.MEMBERS, RequirementParser.SKILLS, RequirementParser.QUESTS,
			RequirementParser.VARBITS, RequirementParser.VARPS, RequirementParser.ITEMS, "GroupStorage"),
		EXITS("exits.tsv", "Origin", "Destination", "Option", "Object", "ObjectId", "Chat", "Closed"),
		ROW_OBJECTS("row-objects.tsv", "Origin", "Destination", "Option", "Object", "ObjectId", "Chat"),
		NODES("nodes.tsv", "id", "x", "y", "z", "placedX", "placedY", "placedZ", "kinds");

		private final String file;
		private final List<String> columns;

		Table(String file, String... columns)
		{
			this.file = file;
			this.columns = List.of(columns);
		}

		private void checkHeader(String line)
		{
			List<String> found = List.of(line.split("\t", -1));
			if (!found.equals(columns))
			{
				throw new IllegalStateException(file + " has the columns " + found + ", WalkLoader reads " + columns
					+ ": the walk generator and the loader disagree");
			}
		}
	}

	private static final class Varints
	{
		private final byte[] data;
		private int at;

		Varints(byte[] data)
		{
			this.data = data;
		}

		int next()
		{
			int value = 0;
			for (int shift = 0; ; shift += 7)
			{
				if (at >= data.length)
				{
					throw new IllegalStateException("walk data ends early");
				}
				int b = data[at++];
				value |= (b & 0x7F) << shift;
				if ((b & 0x80) == 0)
				{
					return value;
				}
			}
		}
	}
}
