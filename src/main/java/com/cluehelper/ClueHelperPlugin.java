package com.cluehelper;

import com.cluehelper.guide.*;
import com.cluehelper.player.*;
import com.cluehelper.route.Routes;
import com.cluehelper.show.*;
import com.cluehelper.step.StepWatcher;
import com.cluehelper.travel.*;
import com.google.inject.Provides;
import javax.inject.Inject;
import net.runelite.client.config.*;
import net.runelite.client.plugins.*;
import net.runelite.client.plugins.banktags.BankTagsPlugin;
import net.runelite.client.plugins.cluescrolls.ClueScrollPlugin;

@PluginDescriptor(
	name = "Clue Helper",
	description = "A click-by-click guide to every clue step, routed from what you own",
	tags = {"clue", "scroll", "treasure", "trail", "route", "teleport", "guide"}
)
@PluginDependency(BankTagsPlugin.class)
@PluginDependency(ClueScrollPlugin.class)
public class ClueHelperPlugin extends Plugin
{
	@Inject
	ClueInHand clueInHand;

	@Inject
	PlayerReader playerReader;

	@Inject
	FactWatcher factWatcher;

	@Inject
	StepWatcher stepWatcher;

	@Inject
	Transports transports;

	@Inject
	Walks walks;

	@Inject
	Routes routes;

	@Inject
	Guide guide;

	@Inject
	MoveClicks moveClicks;

	@Inject
	Box box;

	@Inject
	TargetFinder targetFinder;

	@Inject
	WithdrawTab withdrawTab;

	@Inject
	NumberPrompt numberPrompt;

	@Inject
	WayMarks wayMarks;

	@Inject
	LeftClicks leftClicks;

	@Inject
	MenuMarks menuMarks;

	@Inject
	SceneMarks sceneMarks;

	@Inject
	InterfaceMarks interfaceMarks;

	@Provides
	ClueHelperConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(ClueHelperConfig.class);
	}

	@Override
	protected void startUp()
	{
		factWatcher.start();
		stepWatcher.start();
		playerReader.start();
		transports.load();
		walks.load();
		clueInHand.start();
		routes.start();
		guide.start();
		moveClicks.start();
		box.start();
		withdrawTab.start();
		numberPrompt.start();
		targetFinder.start();
		wayMarks.start();
		leftClicks.start();
		menuMarks.start();
		sceneMarks.start();
		interfaceMarks.start();
	}

	@Override
	protected void shutDown()
	{
		interfaceMarks.stop();
		sceneMarks.stop();
		menuMarks.stop();
		wayMarks.stop();
		targetFinder.stop();
		numberPrompt.stop();
		withdrawTab.stop();
		box.stop();
		moveClicks.stop();
		guide.stop();
		routes.stop();
		clueInHand.stop();
		playerReader.stop();
		stepWatcher.stop();
		factWatcher.stop();
	}
}
