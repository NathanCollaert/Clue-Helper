package com.cluehelper;

import com.cluehelper.guide.*;
import com.cluehelper.hotcold.HotColdService;
import com.cluehelper.link.*;
import com.cluehelper.memory.*;
import com.cluehelper.player.*;
import com.cluehelper.poh.PohService;
import com.cluehelper.route.*;
import com.cluehelper.transport.*;
import com.cluehelper.ui.*;
import com.google.inject.Provides;
import java.util.*;
import javax.inject.Inject;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.*;
import net.runelite.client.plugins.*;
import net.runelite.client.plugins.banktags.BankTagsPlugin;
import net.runelite.client.plugins.cluescrolls.ClueScrollPlugin;
import net.runelite.client.ui.overlay.*;

@PluginDescriptor(
	name = "Clue Helper",
	description = "A click-by-click guide to every clue step, routed from the teleports you own",
	tags = {"clue", "clues", "scroll", "treasure", "trails", "guide", "helper", "route", "teleport", "fastest", "step", "navigation", "highlight", "hot", "cold", "stash"}
)
@PluginDependency(ClueScrollPlugin.class)
@PluginDependency(BankTagsPlugin.class)
public class ClueHelperPlugin extends Plugin
{
	private static final String AVOID_WILDERNESS_KEY = "avoidWilderness";
	/** The on/off setting merged into Avoid Wilderness's Always. */
	private static final String OLD_STOP_WILDERNESS_KEY = "stopWildernessClues";
	private static final String OLD_HARDCORE_ONLY = "HARDCORE_ONLY";

	@Inject
	ClueLink clueLink;

	@Inject
	ThreeStepSwap threeStepSwap;

	@Inject
	MemoryStore memory;

	@Inject
	BankMemory bankMemory;

	@Inject
	StashMemory stashMemory;

	@Inject
	CheckLines checkLines;

	@Inject
	GrownPatches grownPatches;

	@Inject
	UnlockMemory unlocks;

	@Inject
	KeyRingMemory keyRing;

	@Inject
	PohService poh;

	@Inject
	PlayerModel playerModel;

	@Inject
	AvailabilityService availability;

	@Inject
	BundledData bundledData;

	@Inject
	PlannerRunner planner;

	@Inject
	RoutePlanner routes;

	@Inject
	StepGuide guide;

	@Inject
	ActWatcher actWatcher;

	@Inject
	HotColdService hotCold;

	@Inject
	ClientThread clientThread;

	@Inject
	Client client;

	@Inject
	ClueHelperConfig config;

	@Inject
	ConfigManager configManager;

	@Inject
	OverlayManager overlayManager;

	@Inject
	ItemHighlightOverlay itemOverlay;

	@Inject
	WidgetHighlightOverlay widgetOverlay;

	@Inject
	MenuLineOverlay menuLineOverlay;

	@Inject
	MenuLines menuLines;

	@Inject
	EasyTeleportsNames easyTeleportsNames;

	@Inject
	SceneOverlay sceneOverlay;

	@Inject
	MinimapPathOverlay minimapPathOverlay;

	@Inject
	GuideOverlay guideOverlay;
	@Inject
	GuideBoxPresenter box;
	@Inject
	CoreBoxMerge coreBoxMerge;

	@Inject
	SceneDoors sceneDoors;

	@Inject
	WithdrawTab withdrawTab;

	@Inject
	FairyLogFilter fairyLogFilter;

	@Inject
	RouteReport routeReport;


	final List<Runnable> unregister = new ArrayList<>();
	boolean shownWorking;
	List<Object> shownBoxLines = List.of();

	@Provides
	ClueHelperConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(ClueHelperConfig.class);
	}

	@Override
	protected void startUp()
	{
		bundledData.load();
		carryOverWildernessSettings();
		guideOverlay.show(GuideBox.EMPTY);
		clueLink.start();
		playerModel.start();
		poh.start();
		availability.start();
		bundledData.getCatalog().thenAccept(availability::setCatalog);
		routes.start();
		guide.start();
		hotCold.start();
		clientThread.invoke(bankMemory::start);
		withdrawTab.start();
		routeReport.start();
		unregister.add(routes.addListener(plan -> box.refresh()));
		unregister.add(guide.addListener(box::refresh));
		unregister.add(hotCold.addListener(box::refresh));
		for (Overlay overlay : overlays())
		{
			overlayManager.add(overlay);
		}
		clientThread.invokeLater(box::refresh);
		clientThread.invokeLater(this::mergeCoreBox);
	}

	@Override
	protected void shutDown()
	{
		for (Overlay overlay : overlays())
		{
			overlayManager.remove(overlay);
		}
		boolean coreActive = clueLink.isActive();
		clientThread.invoke(() ->
		{
			coreBoxMerge.giveBack(coreActive);
			menuLines.colourLines(null, null, false);
		});
		memory.saveHeld();
		unregister.forEach(Runnable::run);
		unregister.clear();
		routeReport.stop();
		withdrawTab.stop();
		hotCold.stop();
		guide.stop();
		routes.stop();
		planner.cancelAll();
		availability.stop();
		poh.stop();
		playerModel.stop();
		clueLink.stop();
	}

	@Subscribe
	public void onPluginChanged(PluginChanged event)
	{
		easyTeleportsNames.onPluginChanged();
		if (clueLink.onPluginChanged(event))
		{
			clientThread.invokeLater(box::refresh);
			clientThread.invokeLater(this::mergeCoreBox);
		}
	}

	/** Runs after core's priority-0 handlers, which update its clue. */
	@Subscribe(priority = -1)
	public void onGameTick(GameTick tick)
	{
		if (clueLink.onGameTick())
		{
			box.refresh();
			mergeCoreBox();
		}
		bankMemory.onGameTick();
		poh.onGameTick();
		menuLines.takeFreshList(grownPatches::onListMenu);
		unlocks.onGameTick();
		playerModel.onGameTick();
		availability.onGameTick();
		routes.onGameTick();
		hotCold.onGameTick();
		guide.onGameTick();
		withdrawTab.refresh();
		fairyLogFilter.refresh();
		List<Object> boxLines = Arrays.asList(threeStepSwap.headline(), threeStepSwap.notes(), guide.getPrayerWarning());
		if (planner.isWorking() != shownWorking || !boxLines.equals(shownBoxLines))
		{
			shownWorking = planner.isWorking();
			shownBoxLines = boxLines;
			box.refresh();
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		playerModel.onItemContainerChanged(event);
		bankMemory.onItemContainerChanged(event);
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		bankMemory.onWidgetLoaded(event);
		guide.onWidgetLoaded(event);
		withdrawTab.onWidgetLoaded(event);
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed event)
	{
		bankMemory.onWidgetClosed(event);
		menuLines.onWidgetClosed(event);
		withdrawTab.onWidgetClosed(event);
	}

	@Subscribe
	public void onClientTick(ClientTick tick)
	{
		colourMenuLines();
	}

	private void colourMenuLines()
	{
		menuLines.colourLines(guide.getHighlights().getMenuTarget(), guide.getHighlights().getScroll(), config.highlightMenus());
	}

	/** Runs after Menu Entry Swapper's swaps, so the menu's top entry is the real left click. */
	@Subscribe(priority = -1)
	public void onPostMenuSort(PostMenuSort event)
	{
		guide.onPostMenuSort();
	}

	@Subscribe
	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		threeStepSwap.onMenuEntryAdded(event);
	}

	@Subscribe
	public void onItemSpawned(ItemSpawned event)
	{
		threeStepSwap.onItemSpawned(event);
	}

	@Subscribe
	public void onItemDespawned(ItemDespawned event)
	{
		threeStepSwap.onItemDespawned(event);
	}

	/** Runs after other plugins build the menu, and only recolours the guide's options in it. */
	@Subscribe(priority = -1)
	public void onMenuOpened(MenuOpened event)
	{
		menuLines.colourMenu(guide.getHighlights().getMenuTarget(), config.highlightMenus());
		menuLines.colourMenu(guide.getHighlights().getOptionTarget(), config.highlightMenus());
		for (MenuTarget pathObject : sceneOverlay.pathObjectTargets())
		{
			menuLines.colourMenu(pathObject, config.highlightMenus());
		}
	}

	/** Reads the menu scripts' arguments before better-teleport-menu (priority 1) rewrites them. */
	@Subscribe(priority = 2)
	public void onScriptPreFired(ScriptPreFired event)
	{
		menuLines.onScriptPreFired(event);
	}

	@Subscribe
	public void onScriptPostFired(ScriptPostFired event)
	{
		withdrawTab.onScriptPostFired(event);
		fairyLogFilter.onScriptPostFired(event);
		if (event.getScriptId() == FairyLogFilter.BUILD_LOG_SCRIPT)
		{
			// The game can build the travel log again every frame, putting back its own colours before the frame is drawn.
			colourMenuLines();
		}
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		stashMemory.onMenuOptionClicked(event);
		keyRing.onMenuOptionClicked(event);
		sceneDoors.onMenuOptionClicked(event);
		bankMemory.onMenuOptionClicked(event);
		poh.onMenuOptionClicked(event);
		guide.onMenuOptionClicked(event);
		checkLines.onMenuOptionClicked(event);
		sceneOverlay.onMenuOptionClicked(event);
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		playerModel.onVarbitChanged(event);
		poh.onVarbitChanged(event);
	}

	@Subscribe
	public void onStatChanged(StatChanged event)
	{
		playerModel.onStatChanged();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		playerModel.onGameStateChanged(event);
		routes.onGameStateChanged(event);
		bankMemory.onGameStateChanged(event);
		poh.onGameStateChanged(event);
		unlocks.onGameStateChanged(event);
		guide.onGameStateChanged(event);
		threeStepSwap.onGameStateChanged(event);
		sceneDoors.onGameStateChanged(event);
		sceneOverlay.onGameStateChanged(event);
		if (event.getGameState() == GameState.LOGIN_SCREEN || event.getGameState() == GameState.HOPPING)
		{
			memory.saveHeld();
		}
	}

	@Subscribe
	public void onClientShutdown(ClientShutdown event)
	{
		memory.saveHeld();
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		hotCold.onChatMessage(event);
		actWatcher.onChatMessage(event);
		guide.onChatMessage(event);
		stashMemory.onChatMessage(event);
		unlocks.onChatMessage(event);
		sceneDoors.onChatMessage(event);
		if (checkLines.onChatMessage(event))
		{
			playerModel.onChargesLearned();
		}
		if (MusicTracks.tellsOfAnUnlock(event))
		{
			playerModel.onMusicTrackUnlocked();
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		easyTeleportsNames.onConfigChanged(event);
		if (grownPatches.isOurs(event))
		{
			playerModel.onGrownPatchChanged();
		}
		if (!ClueHelperConfig.GROUP.equals(event.getGroup()))
		{
			return;
		}
		availability.onConfigChanged();
		clientThread.invokeLater(box::refresh);
		clientThread.invokeLater(this::mergeCoreBox);
		if (AVOID_WILDERNESS_KEY.equals(event.getKey()))
		{
			clientThread.invokeLater(() ->
			{
				hotCold.onConfigChanged();
				box.refresh();
			});
		}
	}

	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged event)
	{
		memory.reload();
		bankMemory.onProfileChanged();
		poh.onProfileChanged();
		hotCold.onProfileChanged();
	}

	/** Stop Wilderness clues on becomes Always; Hardcore only becomes Avoid. */
	private void carryOverWildernessSettings()
	{
		if (Boolean.TRUE.toString().equals(configManager.getConfiguration(ClueHelperConfig.GROUP, OLD_STOP_WILDERNESS_KEY)))
		{
			configManager.setConfiguration(ClueHelperConfig.GROUP, AVOID_WILDERNESS_KEY, AvoidWilderness.ALWAYS);
		}
		else if (OLD_HARDCORE_ONLY.equals(configManager.getConfiguration(ClueHelperConfig.GROUP, AVOID_WILDERNESS_KEY)))
		{
			configManager.setConfiguration(ClueHelperConfig.GROUP, AVOID_WILDERNESS_KEY, AvoidWilderness.AVOID);
		}
		configManager.unsetConfiguration(ClueHelperConfig.GROUP, OLD_STOP_WILDERNESS_KEY);
	}

	/** Reads core's state when it runs, so a call queued before shutDown finds core inactive and changes nothing. */
	private void mergeCoreBox()
	{
		coreBoxMerge.apply(clueLink.isActive() ? clueLink.getCore() : null);
	}

	private Overlay[] overlays()
	{
		return new Overlay[]{itemOverlay, widgetOverlay, sceneOverlay, minimapPathOverlay, menuLineOverlay, guideOverlay};
	}
}
