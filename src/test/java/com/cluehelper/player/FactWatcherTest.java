package com.cluehelper.player;

import static org.junit.Assert.assertEquals;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Fact;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

public class FactWatcherTest
{
	/** The lines as they were read in the game, each with the count it tells. */
	private static final Map<String, Map<String, Integer>> COUNT_BY_LINE_BY_FACT = Map.of(
		"pendant of ates charges", Map.of("The pendant has 651 charges.", 651),
		"ring of shadows charges", Map.of("Your ring of shadows has 885 charges remaining.", 885),
		"giantsoul amulet charges", Map.of("Your Giantsoul amulet has 846 charges left powering it.", 846),
		"sailors amulet charges", Map.of("The amulet has 9,882 charges.", 9882),
		"pharaohs sceptre charges", Map.of("Your sceptre has 38 charges left.", 38),
		"chronicle charges", Map.of("Your book has 86 charges left.", 86),
		"canoe axe", Map.of("Barfy Bill|I'll hold onto that axe for you.", 1));

	@Test
	public void aLineSeenInTheGameTellsItsCount()
	{
		Map<String, Fact> factByName = new BakedFile(RuneLiteAPI.GSON).load("facts", Fact.class).stream()
			.collect(Collectors.toMap(Fact::getName, Function.identity()));
		COUNT_BY_LINE_BY_FACT.forEach((name, countByLine) -> countByLine.forEach((line, count) ->
			assertEquals(line, OptionalInt.of(count), FactWatcher.toldBy(line, factByName.get(name)))));
		assertEquals(OptionalInt.empty(),
			FactWatcher.toldBy("You have no charges.", factByName.get("pendant of ates charges")));
	}
}
