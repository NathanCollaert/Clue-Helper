package com.cluehelper.memory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Map;
import org.junit.Test;

/** A renamed key or field in a stored type silently wipes that memory for every player. */
public class StoredShapesTest
{
	private static final String[][] SLOTS = {
		{"bank", "com.cluehelper.memory.BankMemory$Seen"},
		{"groupStorage", "com.cluehelper.memory.BankMemory$Seen"},
		{"bankPin", "com.cluehelper.memory.BankMemory$Pin"},
		{"huntsmansKit", "com.cluehelper.memory.BankMemory$Seen"},
		{"spiritTrees", "com.cluehelper.memory.GrownPatches$Patches"},
		{"keyRing", "com.cluehelper.memory.KeyRingMemory$Ring"},
		{"stash", "com.cluehelper.memory.StashMemory$Units"},
		{"balloonStoredLogs", "com.cluehelper.memory.UnlockMemory$Learned"},
		{"waysIn", "com.cluehelper.memory.WayInMemory$Ways"},
		{"leftClicks", "com.cluehelper.guide.LeftClicks$Learned"},
		{"threeStepSwap", "com.cluehelper.link.ThreeStepSwap$Clues"},
		{"checkLines", "com.cluehelper.player.CheckLines$Remembered"},
		{"poh", "com.cluehelper.poh.PohService$Profile"},
		{"hotColdLogs", "com.cluehelper.hotcold.FeelLogs"},
	};

	@Test
	public void everyStoredShapeReadsBackUnchanged() throws Exception
	{
		for (String[] slot : SLOTS)
		{
			String stored = fixture(slot[0]);
			String rewritten = new Gson().toJson(read(slot[0], slot[1], stored));
			assertEquals(slot[0], new JsonParser().parse(stored), new JsonParser().parse(rewritten));
		}
	}

	@Test
	public void anEmptyObjectReadsWithEveryCollectionPresent() throws Exception
	{
		for (String[] slot : SLOTS)
		{
			Object read = read(slot[0], slot[1], "{}");
			for (Field field : read.getClass().getDeclaredFields())
			{
				if (Collection.class.isAssignableFrom(field.getType()) || Map.class.isAssignableFrom(field.getType()))
				{
					field.setAccessible(true);
					assertNotNull(slot[0] + "." + field.getName(), field.get(read));
				}
			}
		}
	}

	private static Object read(String key, String type, String json) throws ClassNotFoundException
	{
		FakeProfileConfig profile = new FakeProfileConfig();
		profile.logIn("main");
		profile.values("main").put(key, json);
		Object read = profile.newStore().slot(key, Class.forName(type), () -> null).get();
		assertNotNull(key + " reads as nothing", read);
		return read;
	}

	private static String fixture(String key) throws IOException
	{
		try (InputStream in = StoredShapesTest.class.getResourceAsStream("/memory/" + key + ".json"))
		{
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
