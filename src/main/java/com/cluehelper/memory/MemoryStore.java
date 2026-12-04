package com.cluehelper.memory;

import com.cluehelper.ClueHelperConfig;
import com.google.gson.Gson;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import javax.inject.*;
import lombok.*;
import net.runelite.client.config.ConfigManager;

/**
 * Nothing is read or written until the client has a RuneScape profile, which needs a login; before that every slot
 * holds its fresh value in memory only.
 */
@Singleton
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class MemoryStore
{
	final ProfileConfig profile;
	final Gson gson;
	final List<MemorySlot<?>> slots = new CopyOnWriteArrayList<>();
	final AtomicLong version = new AtomicLong();

	@Inject
	MemoryStore(ConfigManager configManager, Gson gson)
	{
		this(new RuneLiteProfileConfig(configManager), gson);
	}

	/**
	 * Create each slot once and keep it: the store holds on to every slot it makes.
	 *
	 * @param fresh the value of a profile that has none stored, or whose stored JSON is unreadable
	 */
	public <T> MemorySlot<T> slot(String key, Class<T> type, Supplier<T> fresh)
	{
		MemorySlot<T> slot = new MemorySlot<>(key, type, fresh, profile, gson, version::incrementAndGet);
		slots.add(slot);
		return slot;
	}

	/** Call on {@code RuneScapeProfileChanged}. */
	public void reload()
	{
		for (MemorySlot<?> slot : slots)
		{
			slot.forget();
		}
		version.incrementAndGet();
	}

	/** Writes every held value: call before the plugin or the client stops. */
	public void saveHeld()
	{
		slots.forEach(MemorySlot::saveHeld);
	}

	/** Moves on whenever a slot is set or the profile's slots are reloaded. */
	public long getVersion()
	{
		return version.get();
	}

	@RequiredArgsConstructor
	private static final class RuneLiteProfileConfig implements ProfileConfig
	{
		final ConfigManager configManager;

		@Override
		public String profileKey()
		{
			return configManager.getRSProfileKey();
		}

		@Override
		public String get(String key)
		{
			return configManager.getRSProfileConfiguration(ClueHelperConfig.GROUP, key);
		}

		@Override
		public void set(String key, String value)
		{
			configManager.setRSProfileConfiguration(ClueHelperConfig.GROUP, key, value);
		}
	}
}
