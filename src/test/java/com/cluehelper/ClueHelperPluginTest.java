package com.cluehelper;

import com.cluehelper.dev.UiWatchdogPlugin;
import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

/** Dev launcher, started by `gradlew dev`. */
public class ClueHelperPluginTest
{
	/** Set by {@code gradlew dev -Pperf}; {@value #PLAIN} loads Clue Helper alone, so the heap holds no dev classes. */
	static final String PERF = "cluehelper.perf";
	private static final String PLAIN = "plain";

	public static void main(String[] args) throws Exception
	{
		if (PLAIN.equals(System.getProperty(PERF)))
		{
			ExternalPluginManager.loadBuiltin(ClueHelperPlugin.class);
		}
		else
		{
			ExternalPluginManager.loadBuiltin(ClueHelperPlugin.class, ClueHelperDevPlugin.class, UiWatchdogPlugin.class);
		}
		RuneLite.main(args);
	}
}
