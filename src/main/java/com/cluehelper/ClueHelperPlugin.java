package com.cluehelper;

import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.client.config.RuneScapeProfileType;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;

@PluginDescriptor(
	name = "Clue Helper",
	description = "A click-by-click guide to every clue step, routed from what you own",
	tags = {"clue", "scroll", "treasure", "trail", "route", "teleport", "guide"}
)
public class ClueHelperPlugin extends Plugin
{
	@Inject
	Client client;

	public boolean onSpecialWorld()
	{
		return RuneScapeProfileType.getCurrent(client) != RuneScapeProfileType.STANDARD;
	}
}
