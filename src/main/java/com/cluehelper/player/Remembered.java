package com.cluehelper.player;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.util.*;
import java.util.stream.Collectors;
import javax.inject.*;
import net.runelite.client.config.ConfigManager;

/**
 * What the plugin knows about the player that the client cannot be asked for: a thing seen once, such as an
 * item's charges or a kill. Used on the client thread only.
 */
@Singleton
public class Remembered
{
	// Never renamed: a rename loses what every account has remembered.
	private static final String CONFIG_GROUP = "cluehelper";
	private static final String CONFIG_KEY = "remembered";
	private static final long MILLIS_PER_MINUTE = 60_000;

	public enum Life
	{
		FOR_A_STEP, UNTIL_SEEN_AGAIN, UNTIL_NEXT_CHECKED, FOR_GOOD
	}

	@lombok.Value
	public static class Value
	{
		int value;
		Life life;
		long minuteLastSeen;
	}

	@Inject
	ConfigManager configManager;

	@Inject
	Gson gson;

	Map<String, Value> values = new HashMap<>();

	public void learn(String name, int value, Life life)
	{
		values.put(name, new Value(value, life, System.currentTimeMillis() / MILLIS_PER_MINUTE));
		if (life != Life.FOR_A_STEP)
		{
			save();
		}
	}

	public void forgetTheStep()
	{
		values.values().removeIf(value -> value.getLife() == Life.FOR_A_STEP);
	}

	public Map<String, Value> values()
	{
		return Map.copyOf(values);
	}

	/** Takes up what the account that is logged in had remembered. There is no account before a login. */
	void load()
	{
		String saved = configManager.getRSProfileConfiguration(CONFIG_GROUP, CONFIG_KEY);
		values = saved == null ? new HashMap<>()
			: gson.fromJson(saved, new TypeToken<HashMap<String, Value>>()
			{
			}.getType());
	}

	private void save()
	{
		Map<String, Value> kept = values.entrySet().stream()
			.filter(entry -> entry.getValue().getLife() != Life.FOR_A_STEP)
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
		configManager.setRSProfileConfiguration(CONFIG_GROUP, CONFIG_KEY, gson.toJson(kept));
	}
}
