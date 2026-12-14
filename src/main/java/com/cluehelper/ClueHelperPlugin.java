package com.cluehelper;

import com.cluehelper.player.*;
import com.cluehelper.travel.Transports;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.client.config.RuneScapeProfileType;
import net.runelite.client.plugins.*;
import net.runelite.client.plugins.cluescrolls.ClueScrollPlugin;

@PluginDescriptor(
	name = "Clue Helper",
	description = "A click-by-click guide to every clue step, routed from what you own",
	tags = {"clue", "scroll", "treasure", "trail", "route", "teleport", "guide"}
)
@PluginDependency(ClueScrollPlugin.class)
public class ClueHelperPlugin extends Plugin
{
	@Inject
	Client client;

	@Inject
	ClueInHand clueInHand;

	@Inject
	PlayerReader playerReader;

	@Inject
	Transports transports;

	@Override
	protected void startUp()
	{
		playerReader.start();
		transports.load();
		clueInHand.start();
	}

	@Override
	protected void shutDown()
	{
		clueInHand.stop();
		playerReader.stop();
	}

	public boolean onSpecialWorld()
	{
		return RuneScapeProfileType.getCurrent(client) != RuneScapeProfileType.STANDARD;
	}
}
