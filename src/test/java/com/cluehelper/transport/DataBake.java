package com.cluehelper.transport;

import com.cluehelper.memory.AllotmentStages;
import com.cluehelper.player.RuneLoader;
import com.cluehelper.route.WalkLoader;
import com.cluehelper.step.StepLoader;
import com.google.gson.*;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;
import java.util.zip.GZIPOutputStream;
import net.runelite.http.api.RuneLiteAPI;

/**
 * Turns the source tables into the data the plugin loads, so the parsing never ships: the teleport catalog
 * ({@code catalog.json}), the walk data ({@code walk/walk.json} and {@code walk/columns.bin}, see {@link WalkLoader}),
 * the step data ({@code step/steps.json}, see {@link StepLoader}), the rune model ({@code player/runes.json}, see
 * {@link RuneLoader}), and in {@code tables.tsv} the gameval values, each written after its constant's name, and the
 * allotment growth table (see {@link AllotmentStages}). Run with {@code gradlew bakeData} after Clue-Helper-Tools regenerates the catalog,
 * the walk data or the step data; {@code BakedDataTest}
 * fails while the baked files are out of date.
 */
public final class DataBake
{
	static final Path CATALOG = Paths.get("src/main/resources/com/cluehelper/transport/catalog.json");
	static final Path TABLES = Paths.get("src/main/resources/com/cluehelper/tables.tsv");
	private static final Pattern GAMEVAL_CELL = Pattern.compile("((?:ItemID|VarbitID|VarPlayerID|InterfaceID|ObjectID|NpcID)(?:\\.\\w+)+?)(=-?\\d+)?");
	/** Sets iterate in a different order each run; sorted, a bake of unchanged tables writes the same file. */
	private static final JsonSerializer<Set<?>> SORTED_SETS = (set, type, context) ->
		context.serialize(set.stream().map(String::valueOf).sorted().toArray(String[]::new));
	static final Gson GSON = RuneLiteAPI.GSON.newBuilder().registerTypeHierarchyAdapter(Set.class, SORTED_SETS).create();
	private static final Gson INDENTED = GSON.newBuilder().setPrettyPrinting().create();

	private DataBake()
	{
	}

	public static void main(String[] args) throws IOException
	{
		Files.writeString(CATALOG, fieldPerLine(GSON.toJsonTree(CatalogLoader.load())), StandardCharsets.UTF_8);
		WalkLoader.Baked walk = WalkLoader.loadWalkingExits();
		Files.writeString(WalkLoader.JSON, walkJson(walk), StandardCharsets.UTF_8);
		try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(WalkLoader.COLUMNS)))
		{
			out.write(walk.getColumns());
		}
		Files.writeString(StepLoader.JSON, stepsJson(), StandardCharsets.UTF_8);
		Files.writeString(RuneLoader.JSON, fieldPerLine(GSON.toJsonTree(RuneLoader.load())), StandardCharsets.UTF_8);
		Files.writeString(TABLES, String.join("\n", tablesWithValues()) + "\n", StandardCharsets.UTF_8);
		System.out.println("baked " + CATALOG + ", " + WalkLoader.JSON + ", " + WalkLoader.COLUMNS + ", " + StepLoader.JSON + ", " + RuneLoader.JSON + " and " + TABLES);
	}

	static String walkJson(WalkLoader.Baked walk)
	{
		return recordPerLine(GSON.toJsonTree(walk.getJson()));
	}

	static String stepsJson() throws IOException
	{
		return fieldPerLine(StepLoader.tree(StepLoader.load()));
	}

	/**
	 * Every field on a line of its own, indented: a pull request shows which field of which step or row changed, not a
	 * whole record's line. The steps, the catalog and the rune model are written so; the jar compresses the indents away.
	 */
	static String fieldPerLine(JsonElement json)
	{
		return INDENTED.toJson(json) + "\n";
	}

	/**
	 * Each item of a top-level list or map on a line of its own, so a bake pull request shows which records changed.
	 * Gson reads it exactly as the same JSON on one line.
	 */
	static String recordPerLine(JsonElement json)
	{
		Stream<String> members = json.getAsJsonObject().entrySet().stream()
			.map(member -> GSON.toJson(member.getKey()) + ":" + itemPerLine(member.getValue()));
		return lines(members, "{", "}") + "\n";
	}

	private static String itemPerLine(JsonElement value)
	{
		if (value.isJsonArray())
		{
			return lines(StreamSupport.stream(value.getAsJsonArray().spliterator(), false).map(GSON::toJson), "[", "]");
		}
		if (value.isJsonObject())
		{
			return lines(value.getAsJsonObject().entrySet().stream()
				.map(entry -> GSON.toJson(entry.getKey()) + ":" + GSON.toJson(entry.getValue())), "{", "}");
		}
		return GSON.toJson(value);
	}

	private static String lines(Stream<String> items, String open, String close)
	{
		List<String> all = items.collect(Collectors.toList());
		return all.isEmpty() ? open + close : all.stream().collect(Collectors.joining(",\n", open + "\n", "\n" + close));
	}

	/** The tables file with every gameval cell's value written after its name, and the allotment table from core. */
	static List<String> tablesWithValues() throws IOException
	{
		List<String> allotmentRows = AllotmentStages.rows();
		List<String> lines = new ArrayList<>();
		for (String line : Files.readAllLines(TABLES, StandardCharsets.UTF_8))
		{
			if (!line.startsWith(AllotmentStages.TABLE + "\t"))
			{
				lines.add(line.startsWith("#") ? line : Arrays.stream(line.split("\t", -1)).map(DataBake::withValue)
					.collect(Collectors.joining("\t")));
			}
			else
			{
				lines.addAll(allotmentRows);
				allotmentRows = List.of();
			}
		}
		return lines;
	}

	private static String withValue(String cell)
	{
		Matcher gameval = GAMEVAL_CELL.matcher(cell);
		return gameval.matches() ? gameval.group(1) + "=" + value(gameval.group(1)) : cell;
	}

	/**
	 * A gameval constant by its source name, such as InterfaceID.Toplevel.STONE3. ObjectID inherits half its constants
	 * from a package-private class, which only an accessible field can read.
	 */
	private static int value(String name)
	{
		int field = name.lastIndexOf('.');
		String owner = "net.runelite.api.gameval." + name.substring(0, field).replace('.', '$');
		try
		{
			Field constant = Class.forName(owner).getField(name.substring(field + 1));
			constant.setAccessible(true);
			return constant.getInt(null);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalArgumentException("no gameval constant " + name, e);
		}
	}
}
