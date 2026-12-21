package com.cluehelper.player;

import com.google.gson.*;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.*;
import java.util.stream.*;
import javax.inject.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.config.ConfigManager;

/**
 * What the plugin knows about the player that the client cannot be asked for: a thing seen once, such as an
 * item's charges or a kill, and what a storage held when the game last sent it. Used on the client thread only.
 */
@Slf4j
@Singleton
public class Remembered
{
	// Never renamed: a rename loses what every account has remembered. No key here or in Storage is one the plugin's
	// first version kept its own form under in this group, such as "remembered", "bank" or "huntsmansKit".
	private static final String CONFIG_GROUP = "cluehelper";
	private static final String CONFIG_KEY = "rememberedValues";
	private static final Type VALUES = new TypeToken<HashMap<String, Value>>()
	{
	}.getType();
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

	/** What the game sends only while a storage is open. Each is kept under its own key, which is never renamed. */
	@RequiredArgsConstructor
	public enum Storage
	{
		BANK(InventoryID.BANK, "bankSeen"),
		GROUP_STORAGE(InventoryID.INV_GROUP_TEMP, "groupStorageSeen"),
		HUNTSMANS_KIT(InventoryID.HUNTSMANS_KIT, "huntsmansKitSeen");

		final int containerId;
		final String configKey;

		public static Optional<Storage> of(int containerId)
		{
			return Stream.of(values()).filter(storage -> storage.containerId == containerId).findFirst();
		}
	}

	/** A storage's items by amount, without placeholders, and the minute the game sent them. */
	@lombok.Value
	public static class Seen
	{
		Map<Integer, Integer> items;
		long minuteLastSeen;
	}

	@Inject
	ConfigManager configManager;

	@Inject
	Gson gson;

	Map<String, Value> values = new HashMap<>();
	Map<Storage, Seen> seen = new EnumMap<>(Storage.class);

	public void learn(String name, int value, Life life)
	{
		values.put(name, new Value(value, life, minuteNow()));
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

	// Saved at each sending: the bank's closing comes before the tick that brings a last withdrawal.
	public void see(Storage storage, Map<Integer, Integer> items)
	{
		Seen sent = new Seen(Map.copyOf(items), minuteNow());
		seen.put(storage, sent);
		configManager.setRSProfileConfiguration(CONFIG_GROUP, storage.configKey, gson.toJson(sent));
	}

	/** Holds the same {@link Seen} from one sending to the next, so comparing two of these never walks a bank. */
	public Map<Storage, Seen> seen()
	{
		return Map.copyOf(seen);
	}

	/** Takes up what the account that is logged in had remembered. There is no account before a login. */
	void load()
	{
		values = valuesFrom(gson, configManager.getRSProfileConfiguration(CONFIG_GROUP, CONFIG_KEY));
		seen = new EnumMap<>(Storage.class);
		for (Storage storage : Storage.values())
		{
			seenFrom(gson, configManager.getRSProfileConfiguration(CONFIG_GROUP, storage.configKey))
				.ifPresent(kept -> seen.put(storage, kept));
		}
	}

	/** What the account remembered, or nothing when it was never saved or does not read. */
	static Map<String, Value> valuesFrom(Gson gson, String saved)
	{
		return Remembered.<HashMap<String, Value>>readFrom(gson, saved, VALUES).orElseGet(HashMap::new);
	}

	/** A saved storage, or nothing when it was never saved or does not read: the next opening fills it again. */
	static Optional<Seen> seenFrom(Gson gson, String saved)
	{
		return Remembered.<Seen>readFrom(gson, saved, Seen.class)
			.filter(kept -> kept.getItems() != null)
			.map(kept -> new Seen(Map.copyOf(kept.getItems()), kept.getMinuteLastSeen()));
	}

	private static <T> Optional<T> readFrom(Gson gson, String saved, Type type)
	{
		try
		{
			return Optional.ofNullable(gson.fromJson(saved, type));
		}
		catch (JsonParseException | IllegalStateException doesNotRead)
		{
			log.warn("A saved value does not read, so nothing of it is remembered", doesNotRead);
			return Optional.empty();
		}
	}

	private void save()
	{
		Map<String, Value> kept = values.entrySet().stream()
			.filter(entry -> entry.getValue().getLife() != Life.FOR_A_STEP)
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
		configManager.setRSProfileConfiguration(CONFIG_GROUP, CONFIG_KEY, gson.toJson(kept));
	}

	private static long minuteNow()
	{
		return System.currentTimeMillis() / MILLIS_PER_MINUTE;
	}
}
