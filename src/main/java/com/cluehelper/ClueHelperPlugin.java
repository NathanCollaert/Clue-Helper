package com.cluehelper;

import com.cluehelper.player.*;
import com.cluehelper.route.Routes;
import com.cluehelper.travel.*;
import com.google.inject.Provides;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.client.config.*;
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
	FactWatcher factWatcher;

	@Inject
	Transports transports;

	@Inject
	Walks walks;

	@Inject
	Routes routes;

	@Provides
	ClueHelperConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(ClueHelperConfig.class);
	}

	@Override
	protected void startUp()
	{
		factWatcher.start();
		playerReader.start();
		transports.load();
		walks.load();
		clueInHand.start();
		routes.start();
	}

	@Override
	protected void shutDown()
	{
		routes.stop();
		clueInHand.stop();
		playerReader.stop();
		factWatcher.stop();
	}

	public boolean onSpecialWorld()
	{
		return RuneScapeProfileType.getCurrent(client) != RuneScapeProfileType.STANDARD;
	}
}
