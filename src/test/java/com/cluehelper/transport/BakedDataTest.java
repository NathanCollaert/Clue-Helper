package com.cluehelper.transport;

import com.cluehelper.Golden;
import com.cluehelper.player.RuneLoader;
import com.cluehelper.route.WalkLoader;
import com.cluehelper.route.WalkTable;
import com.cluehelper.step.StepLoader;
import com.google.gson.Gson;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;
import static org.junit.Assert.*;

/** The shipped data must be what the source tables parse to today. */
public class BakedDataTest
{
	private static final String STALE = " is out of date with its source tables: run gradlew bakeData";
	private static final String BAKE = "run gradlew bakeData";
	private final Gson gson = RuneLiteAPI.GSON;

	@Test
	public void catalogIsBakedFromTheCurrentTables() throws IOException
	{
		assertTrue(DataBake.CATALOG + STALE, CatalogLoader.load().equals(Catalog.read(gson)));
	}

	@Test
	public void walkDataIsBakedFromTheCurrentTables() throws IOException
	{
		WalkLoader.Baked walk = WalkLoader.load();
		assertBaked(WalkLoader.JSON, DataBake.walkJson(walk));
		try (InputStream baked = new GZIPInputStream(Files.newInputStream(WalkLoader.COLUMNS)))
		{
			assertArrayEquals(WalkLoader.COLUMNS + STALE, walk.getColumns(), baked.readAllBytes());
		}
	}

	/** columns.bin has no header: the bake's order and the table's read order must agree column by column. */
	@Test
	public void walkTableReadsEachColumnIntoItsOwnField() throws IOException, ReflectiveOperationException
	{
		WalkTable table = WalkTable.load(gson);
		for (Map.Entry<String, int[]> column : WalkLoader.load().getColumnsByField().entrySet())
		{
			Field field = WalkTable.class.getDeclaredField(column.getKey());
			field.setAccessible(true);
			assertArrayEquals(column.getKey(), column.getValue(), (int[]) field.get(table));
		}
	}

	/**
	 * A gate or bank the parser can't read would bake without the part it couldn't read; catalog rows have
	 * {@code CatalogSchemaTest}. A quest points need below the maximum lands here too: the plugin judges only every quest
	 * point.
	 */
	@Test
	public void walkRequirementsParseWithoutErrors() throws IOException
	{
		assertEquals(List.of(), WalkLoader.requirementErrors());
	}

	@Test
	public void stepDataIsBakedFromTheCurrentStepFiles() throws IOException
	{
		assertBaked(StepLoader.JSON, DataBake.stepsJson());
	}

	@Test
	public void runeModelIsBakedFromTheCurrentCacheSlice() throws IOException
	{
		assertBaked(RuneLoader.JSON, DataBake.fieldPerLine(DataBake.GSON.toJsonTree(RuneLoader.load())));
	}

	@Test
	public void tableValuesMatchTheirGamevalNames() throws IOException
	{
		Golden.assertSameLines(DataBake.TABLES.toString(), DataBake.tablesWithValues(), Files.readAllLines(DataBake.TABLES, StandardCharsets.UTF_8), BAKE);
	}

	/** Line by line, so a stale file fails with its changed lines, whatever line endings the checkout gave it. */
	private static void assertBaked(Path shipped, String baked) throws IOException
	{
		Golden.assertSameLines(shipped.toString(), baked.lines().collect(Collectors.toList()), Files.readAllLines(shipped, StandardCharsets.UTF_8), BAKE);
	}
}
