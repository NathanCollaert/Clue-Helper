package com.cluehelper.show;

import java.io.File;
import java.lang.reflect.*;
import java.util.concurrent.ScheduledExecutorService;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;

/** RuneLite's own settings, held in memory: its `ConfigManager` with no profile behind it and nothing written to disk. */
public final class HeldSettings
{
	private HeldSettings()
	{
	}

	public static ConfigManager empty()
	{
		try
		{
			ScheduledExecutorService neverSaving = (ScheduledExecutorService) Proxy.newProxyInstance(HeldSettings.class.getClassLoader(),
				new Class<?>[]{ScheduledExecutorService.class}, (proxy, asked, arguments) -> null);
			Constructor<?> maker = ConfigManager.class.getDeclaredConstructors()[0];
			maker.setAccessible(true);
			ConfigManager settings = (ConfigManager) maker.newInstance(null, neverSaving, new EventBus(), null, null, null, null, null);
			Field profile = ConfigManager.class.getDeclaredField("configProfile");
			profile.setAccessible(true);
			Constructor<?> ofAFile = profile.getType().getDeclaredConstructor(File.class);
			ofAFile.setAccessible(true);
			profile.set(settings, ofAFile.newInstance(new File("no such profile")));
			return settings;
		}
		catch (ReflectiveOperationException changed)
		{
			throw new IllegalStateException("RuneLite makes its settings in another way now", changed);
		}
	}
}
