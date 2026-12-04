package com.cluehelper.memory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import java.util.Set;
import org.junit.Test;

/** A player's unlocks stored by an older release survive the update: losing them is silent until a route needs one. */
public class UnlockMemoryTest
{
	@Test
	public void mergesTheKeysOfReleasesBefore170()
	{
		Map<String, String> saved = unlocksAfterUpdate("{\"unlocks\":[\"STORED_OAK_LOGS\"],\"version\":1}");

		assertEquals(Set.of("STORED_OAK_LOGS", "XERICS_HONOUR", "DRAGONTOOTH"), readBack(saved));
		assertTrue(saved.get(UnlockMemory.UNLOCKS_KEY).contains("\"version\":" + UnlockMemory.Learned.VERSION));
	}

	private static Map<String, String> unlocksAfterUpdate(String unlocks)
	{
		FakeProfileConfig profile = new FakeProfileConfig();
		profile.logIn("main");
		Map<String, String> saved = profile.values("main");
		saved.put(UnlockMemory.UNLOCKS_KEY, unlocks);
		saved.put("xericsHonour", "{\"learnedAt\":1764000000000}");
		saved.put("dragontoothFreeTrips", "{\"learnedAt\":1764000000000}");
		UnlockMemory memory = new UnlockMemory();
		memory.init(profile.newStore());
		memory.saveMergedOldKeys();
		return saved;
	}

	private static Set<String> readBack(Map<String, String> saved)
	{
		FakeProfileConfig profile = new FakeProfileConfig();
		profile.logIn("main");
		profile.values("main").putAll(saved);
		UnlockMemory memory = new UnlockMemory();
		memory.init(profile.newStore());
		return memory.unlocks();
	}
}
