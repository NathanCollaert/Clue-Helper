package com.cluehelper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.cluehelper.campaign.Campaign;
import com.google.gson.Gson;
import com.cluehelper.campaign.CampaignRecorder;
import com.cluehelper.campaign.Outcome;
import com.cluehelper.dev.DevHarness;
import com.cluehelper.guide.ActWatcher;
import com.cluehelper.guide.LeftClicks;
import com.cluehelper.guide.MenuLines;
import com.cluehelper.guide.StepGuide;
import com.cluehelper.step.SubStep;
import com.cluehelper.hotcold.HotColdService;
import com.cluehelper.link.ClueLink;
import com.cluehelper.link.StepChange;
import com.cluehelper.memory.BankMemory;
import com.cluehelper.memory.GrownPatches;
import com.cluehelper.memory.StashMemory;
import com.cluehelper.player.FakeCarried;
import com.cluehelper.player.PlayerModel;
import com.cluehelper.poh.PohService;
import com.cluehelper.player.Position;
import com.cluehelper.player.PositionRules;
import com.cluehelper.route.GearPieces;
import com.cluehelper.route.LoadedScene;
import com.cluehelper.route.Plan;
import com.cluehelper.route.PlanStart;
import com.cluehelper.route.RoutePlanner;
import com.cluehelper.route.SceneFiles;
import com.cluehelper.route.WildernessRisk;
import com.cluehelper.step.ClueTypes;
import com.cluehelper.step.CoreClues;
import com.cluehelper.step.Stage;
import com.cluehelper.step.Step;
import com.cluehelper.step.StepIndex;
import com.cluehelper.step.StepResolver;
import com.cluehelper.transport.AvailabilitySet;
import com.cluehelper.transport.AvailabilityService;
import com.cluehelper.transport.CatalogRow;
import com.cluehelper.ui.GuideOverlay;
import com.cluehelper.ui.SceneOverlay;
import com.cluehelper.ui.LineLatency;
import com.cluehelper.perf.PluginMeter;
import com.cluehelper.route.RunnerClock;
import com.cluehelper.route.ThreeStepScorer;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.IntSummaryStatistics;
import java.util.stream.Collectors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.ChatMessageType;
import net.runelite.api.GameState;
import net.runelite.api.WorldView;
import net.runelite.api.WallObject;
import net.runelite.api.Tile;
import net.runelite.api.TileObject;
import net.runelite.api.MenuEntry;
import net.runelite.api.ObjectComposition;
import net.runelite.api.Player;
import net.runelite.api.Renderable;
import net.runelite.api.NPC;
import net.runelite.api.Model;
import net.runelite.api.DecorativeObject;
import net.runelite.api.GameObject;
import net.runelite.api.GroundObject;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.CommandExecuted;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.banktags.BankTagsService;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import org.slf4j.LoggerFactory;

/** Dev launcher only: the step campaign, mock clues, traces and game frames, which the plugin jar must not hold. */
@Slf4j
@PluginDescriptor(name = "Clue Helper Dev", description = "Dev only: step campaign, traces and game frames")
public class ClueHelperDevPlugin extends Plugin
{
	private static final String TAG = "[CH-TEST]";
	/** Set by {@code gradlew dev -Pperf}: see {@link #startPerf}. */
	static final boolean PERF = System.getProperty(ClueHelperPluginTest.PERF) != null;
	private static final File PERF_DIR = new File("build/perf");
	private static final File STEP_FRAMES = new File("build/steps");
	private static final File PLAYER_FRAMES = new File("build/player");
	private static final File LANDING_FRAMES = new File("build/landings");
	private static final String LANDING_TAG = "[CH-LAND]";
	private static final File ROUTE_FRAMES = new File("build/routes");
	private static final File SCENES = new File("build/scenes");
	private static final File GUIDE_FRAMES = new File("build/guide");
	/** Only its name counts: frames go to the session's folder, under marks/. */
	private static final File MARK_FRAMES = new File("build/marks");
	private static final String BURST_COMMAND = "ch-burst";
	private static final int BURST_FRAMES = 40;
	/** About 10 s, to see highlights between sub-step changes. */
	private static final int LIVE_FRAME_TICKS = 16;
	private static final int OBJECT_DUMP_TILES = 30;
	private static final String CHALLENGE_COMPLETED = "Skill challenge completed.";
	private static final int MOST_LIVE_FRAMES = 200;
	private static final int MOST_SCENES = 12;
	private static final int LANDING_CANDIDATES = 2;
	private static final int FRAME_NAME_KEY_CHARS = 50;
	private static final int AUTO_RUN_AFTER_TICKS = 5;
	private static final int NO_KEY = -1;
	/** The key a faked act counts as carried until the step changes; {@link #NO_KEY} for none. */
	private int fakeKey = NO_KEY;
	private String lastLineTrace = "";

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private PluginManager pluginManager;

	@Inject
	private EventBus eventBus;

	@Inject
	private ConfigManager configManager;

	@Inject
	private DrawManager drawManager;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private StepResolver stepResolver;

	private ClueHelperPlugin clueHelper;
	/** Built in Clue Helper's own injector, so it shares the plugin's services. */
	private DevHarness harness;
	/** The session's timeline; its folder also holds the session's frames. */
	private TimelineRecorder timeline;
	/** A dev panel mock is the current clue: the game never answers its acts. */
	private volatile boolean mockedClue;
	private final List<Runnable> unregister = new ArrayList<>();
	private int stepFrameCount;
	private int playerFrameCount;
	private int lastAvailableCount = -1;
	private int landingFrameCount;
	private int routeFrameCount;
	private int guideFrameCount;
	private String lastGuideText;
	private int liveFrameCount;
	private String lastPlannedStep;
	private final Set<String> recordedScenes = new HashSet<>();
	private WorldPoint lastTile;
	private MockClues mockClues;
	private WildernessRiskCheck riskCheck;
	private Campaign campaign;
	private boolean campaignResumed;
	private int campaignTicks;
	/** Campaign recordings are written and replayed here, off the client thread. */
	private ExecutorService campaignFiles;
	/** PNG encoding takes seconds of CPU a minute: off RuneLite's shared executor, which other plugins' tasks wait on. */
	private ExecutorService frameWriter;
	private PerfWatch perfWatch;
	private PluginMeter meter;

	@Override
	protected void startUp()
	{
		clueHelper = find(ClueHelperPlugin.class);
		harness = clueHelper.getInjector().getInstance(DevHarness.class);
		harness.start();
		logDebug(HotColdService.class, GrownPatches.class);
		frameWriter = Executors.newSingleThreadExecutor(runnable ->
		{
			Thread thread = new Thread(runnable, "clue-helper-dev-frames");
			thread.setDaemon(true);
			thread.setPriority(Thread.MIN_PRIORITY);
			return thread;
		});
		Gson gson = clueHelper.getInjector().getInstance(Gson.class);
		timeline = new TimelineRecorder(client, service(PlayerModel.class), service(StepGuide.class), service(ClueLink.class),
			service(RoutePlanner.class), service(PohService.class), service(SceneOverlay.class), service(GuideOverlay.class), configManager, gson);
		eventBus.register(timeline);
		unregister.add(() ->
		{
			eventBus.unregister(timeline);
			timeline.stop();
		});
		SCENES.mkdirs();
		unregister.add(service(ClueLink.class).addListener(this::saveStepFrame));
		unregister.add(service(ClueLink.class).addListener((change, step) -> forgetFakeKey(change)));
		unregister.add(() -> clientThread.invokeLater(() -> forgetFakeKey()));
		unregister.add(service(RoutePlanner.class).addListener(this::onPlanned));
		unregister.add(service(StepGuide.class).addListener(this::saveGuideFrames));
		if (PERF)
		{
			startPerf();
		}
		else
		{
			startTraces(gson);
		}
		Map<Class<?>, Object> perfServices = new HashMap<>();
		for (Class<?> type : List.of(PlayerModel.class, AvailabilityService.class, RoutePlanner.class, com.cluehelper.guide.SceneObjects.class,
			com.cluehelper.route.SceneDoors.class, com.cluehelper.route.StepNeeds.class, PohService.class, StepGuide.class, MenuLines.class))
		{
			perfServices.put(type, service(type));
		}
		perfWatch = new PerfWatch(client, perfServices);
		PlanTrace planTrace = new PlanTrace(client, service(RoutePlanner.class));
		unregister.add(planTrace::stop);
		addDevPanel();
		log.info("{} dev plugin up", TAG);
	}

	/** The traces that write frames and timing summaries; a perf run leaves them off, so they cost it nothing. */
	private void startTraces(Gson gson)
	{
		BankTrace bankTrace = new BankTrace(client, service(BankMemory.class), service(StepGuide.class),
			clueHelper.getInjector().getInstance(BankTagsService.class),
			file -> requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, file))));
		eventBus.register(bankTrace);
		unregister.add(() -> eventBus.unregister(bankTrace));
		PohTrace pohTrace = new PohTrace(client, service(StepGuide.class), service(MenuLines.class),
			file -> requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, file))));
		eventBus.register(pohTrace);
		unregister.add(() -> eventBus.unregister(pohTrace));
		NetworkTrace networkTrace = new NetworkTrace(client, file -> requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, file))));
		eventBus.register(networkTrace);
		unregister.add(() -> eventBus.unregister(networkTrace));
		TimingLog timingLog = new TimingLog();
		AnimationTrace animationTrace = new AnimationTrace(client, gson, timingLog);
		ActTrace actTrace = new ActTrace(client, service(StepGuide.class), service(ClueLink.class), gson, timingLog,
			() -> mockedClue);
		WaitWindows windows = new WaitWindows(client, gson, timingLog, timeline.session());
		LockWatch lockWatch = new LockWatch(client);
		List<Object> timingTraces = List.of(lockWatch, animationTrace, new WorldProbe(client),
			new LegTimingTrace(client, service(StepGuide.class), gson, timingLog, windows, lockWatch),
			new CrossingTrace(client, gson, timingLog, windows, lockWatch), new BankStopTrace(client, gson, timingLog), actTrace,
			new StashTrace(client, gson, timingLog), new BookScrollTrace(client, gson, timingLog),
			new WindowTrace(client, service(PohService.class), service(StepGuide.class), windows), new WalkTrace(client, service(StepGuide.class), gson, timingLog));
		timingTraces.forEach(eventBus::register);
		unregister.add(() ->
		{
			timingTraces.forEach(eventBus::unregister);
			animationTrace.stop();
			actTrace.stop();
			timingLog.stop();
		});
		log.info("{} timings go to {}", TAG, TimingLog.DIR.getAbsolutePath());
		FairyDialTrace dialTrace = new FairyDialTrace(client, service(MenuLines.class),
			file -> requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, file))));
		eventBus.register(dialTrace);
		overlayManager.add(dialTrace);
		unregister.add(() ->
		{
			eventBus.unregister(dialTrace);
			overlayManager.remove(dialTrace);
		});
		HotColdTrace hotColdTrace = new HotColdTrace(client, service(HotColdService.class), name ->
			requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, new File(HotColdTrace.FRAMES, name + "-game.png")))));
		unregister.add(hotColdTrace::stop);
	}

	/**
	 * {@code gradlew dev -Pperf}: the plugin's handlers and overlays timed by the meter, its runners by the clock, and each
	 * step or landing timed to its first path line. Reports go to {@code build/perf}.
	 */
	private void startPerf()
	{
		String started = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date());
		RunnerClock runners = new RunnerClock(new File(PERF_DIR, "plans-" + started + ".tsv"));
		unregister.add(runners.timeRoutes(service(RoutePlanner.class), service(ThreeStepScorer.class), client::getTickCount));
		runners.time("hot/cold", service(HotColdService.class), "runner");
		LineLatency latency = new LineLatency(client, clueHelper.getInjector(), timeline::latency);
		latency.timeWalkRunners(runners);
		eventBus.register(latency);
		unregister.add(() ->
		{
			eventBus.unregister(latency);
			latency.stop();
		});
		meter = new PluginMeter(client, eventBus, overlayManager, pluginManager, clueHelper, service(ClueLink.class), runners,
			new File(PERF_DIR, "meter-" + started + ".txt"));
		meter.install();
		eventBus.register(meter);
		unregister.add(() ->
		{
			eventBus.unregister(meter);
			meter.uninstall();
		});
		log.info("{} perf run: frames and traces off, reports in {}", TAG, PERF_DIR.getAbsolutePath());
	}

	/** Their debug lines are what the hot/cold, fairy ring and spirit tree traces read in the log. */
	private static void logDebug(Class<?>... sources)
	{
		for (Class<?> source : sources)
		{
			((Logger) LoggerFactory.getLogger(source)).setLevel(Level.DEBUG);
		}
	}

	private void addDevPanel()
	{
		DevPanel[] panel = new DevPanel[1];
		riskCheck = new WildernessRiskCheck(service(ItemManager.class), service(WildernessRisk.class), service(PlayerModel.class)::now);
		mockClues = new MockClues(client, service(ClueLink.class)::getCore, stepResolver,
			description ->
			{
				mockedClue = description != null;
				timeline.mocked(description);
				SwingUtilities.invokeLater(() -> panel[0].showMock(description));
			});
		campaign = campaign(text -> SwingUtilities.invokeLater(() -> panel[0].showCampaign(text)));
		unregister.add(service(RoutePlanner.class).addInputListener(campaign::onPlan));
		DevPanel.CampaignControls campaignControls = new DevPanel.CampaignControls()
		{
			@Override
			public void finish()
			{
				campaign.finish();
			}

			@Override
			public void actDone()
			{
				clientThread.invokeLater(ClueHelperDevPlugin.this::fakeActDone);
			}

			@Override
			public void bug(String note)
			{
				campaign.bug(note);
			}

			@Override
			public void previous()
			{
				campaign.previous();
			}

			@Override
			public void next()
			{
				campaign.next();
			}

			@Override
			public void stop()
			{
				campaign.stop();
			}
		};
		DevPanel.MockControls controls = new DevPanel.MockControls()
		{
			@Override
			public void walk(List<String> ids, int by)
			{
				clientThread.invokeLater(() -> mockClues.walk(ids, by));
			}

			@Override
			public void clear()
			{
				clientThread.invokeLater(mockClues::clear);
			}

			@Override
			public void random()
			{
				clientThread.invokeLater(mockClues::random);
			}
		};
		List<DevPanel.Action> tools = List.of(
			new DevPanel.Action("Mark this moment", () -> clientThread.invokeLater(this::markMoment)),
			new DevPanel.Action("Objects near the step", () -> clientThread.invokeLater(this::dumpObjectsNearStep)));
		DevPanel.RiskControls riskControls = level -> clientThread.invokeLater(() ->
		{
			WildernessRiskCheck.Result result = riskCheck.check(level);
			SwingUtilities.invokeLater(() -> panel[0].showRisk(result));
		});
		panel[0] = new DevPanel(campaignControls, controls, tools, riskControls);
		NavigationButton button = NavigationButton.builder()
			.tooltip("Clue Helper dev")
			.icon(DevPanel.icon())
			.priority(Integer.MAX_VALUE)
			.panel(panel[0])
			.build();
		clientToolbar.addNavigation(button);
		unregister.add(() -> clientToolbar.removeNavigation(button));
	}

	private Campaign campaign(Consumer<String> show)
	{
		campaignFiles = Executors.newSingleThreadExecutor(runnable ->
		{
			Thread thread = new Thread(runnable, "clue-helper-dev-campaign");
			thread.setDaemon(true);
			return thread;
		});
		Map<String, MockClues.Mock> mocks = new HashMap<>();
		CampaignRecorder recorder = new CampaignRecorder(client, clueHelper.getInjector().getInstance(StashMemory.class),
			clueHelper.getInjector().getInstance(GearPieces.class), service(BankMemory.class), service(PlayerModel.class)::getRuneModel,
			service(WildernessRisk.class));
		return new Campaign(clientThread, recorder,
			() -> campaignSteps(mocks),
			new Campaign.Clues()
			{
				@Override
				public void mock(Campaign.CampaignStep step)
				{
					mockClues.mock(mocks.get(step.getKey()), "campaign");
				}

				@Override
				public void clear()
				{
					mockClues.clear();
				}
			},
			() -> Outcome.guideLines(service(StepGuide.class).getSteps()),
			this::saveCampaignScreenshot,
			show,
			campaignFiles);
	}

	/** Core's clues, one per step key, each with its place in core's lists. */
	private List<Campaign.CampaignStep> campaignSteps(Map<String, MockClues.Mock> mocks)
	{
		List<Campaign.CampaignStep> steps = new ArrayList<>();
		for (MockClues.Mock mock : mockClues.all())
		{
			if (mocks.putIfAbsent(mock.key, mock) != null)
			{
				continue;
			}
			try
			{
				steps.add(new Campaign.CampaignStep(mock.key, mock.tier, mock.type, mock.text, CoreClues.source(mock.clue), mock.target));
			}
			catch (ReflectiveOperationException e)
			{
				log.warn("{} can't place {} in core's lists", TAG, mock.key, e);
			}
		}
		return steps;
	}

	/** No frame while the bank PIN keypad is open; {@code then} runs either way. */
	private void saveCampaignScreenshot(java.nio.file.Path file, Runnable then)
	{
		if (client.getWidget(InterfaceID.BANKPIN_KEYPAD, 0) != null)
		{
			then.run();
			return;
		}
		drawManager.requestNextFrameListener(frame -> frameWriter.execute(() ->
		{
			file.toFile().getParentFile().mkdirs();
			writeImage(frame, file.toFile(), "jpg");
			then.run();
		}));
	}

	/**
	 * Every wall and game object with an option, and every NPC, around the step's tile, or around the player where the
	 * step's tile isn't loaded (inside a cave): what a door, gate, obstacle or way in really is.
	 */
	private void dumpObjectsNearStep()
	{
		SubStep current = service(StepGuide.class).getCurrent();
		WorldPoint stepTile = current == null ? null : current.getWaypoint() != null ? current.getWaypoint() : current.getGoal();
		WorldView view = client.getTopLevelWorldView();
		Player local = client.getLocalPlayer();
		if (view == null || local == null)
		{
			log.info("{} objects: no scene", TAG);
			return;
		}
		WorldPoint player = local.getWorldLocation();
		WorldPoint at = stepTile != null && WorldPoint.isInScene(view, stepTile.getX(), stepTile.getY()) ? stepTile : player;
		log.info("{} objects around {} (player at {}, step tile {})", TAG, text(at), text(player), stepTile == null ? "none" : text(stepTile));
		dumpObjectsAround(view, at);
		if (at.getPlane() != player.getPlane() || at.distanceTo2D(player) > OBJECT_DUMP_TILES)
		{
			log.info("{} objects around the player too, at {}", TAG, text(player));
			dumpObjectsAround(view, player);
		}
		client.addChatMessage(net.runelite.api.ChatMessageType.GAMEMESSAGE, "", "Objects near the step written to the log", null);
	}

	private void dumpObjectsAround(WorldView view, WorldPoint at)
	{
		for (NPC npc : view.npcs())
		{
			if (npc.getWorldLocation().distanceTo2D(at) <= OBJECT_DUMP_TILES)
			{
				log.info("{} npc {} id {} name '{}'", TAG, text(npc.getWorldLocation()), npc.getId(), npc.getName());
			}
		}
		Tile[][][] tiles = view.getScene().getTiles();
		for (int dx = -OBJECT_DUMP_TILES; dx <= OBJECT_DUMP_TILES; dx++)
		{
			for (int dy = -OBJECT_DUMP_TILES; dy <= OBJECT_DUMP_TILES; dy++)
			{
				int x = at.getX() + dx - view.getBaseX();
				int y = at.getY() + dy - view.getBaseY();
				Tile tile = x < 0 || y < 0 || x >= tiles[at.getPlane()].length || y >= tiles[at.getPlane()][x].length ? null
					: tiles[at.getPlane()][x][y];
				if (tile == null)
				{
					continue;
				}
				boolean beside = Math.abs(dx) <= 2 && Math.abs(dy) <= 2;
				WallObject wall = tile.getWallObject();
				if (wall != null)
				{
					logObject("wall", beside, at.dx(dx).dy(dy), wall.getId(), wall.getConfig(), "orientation " + wall.getOrientationA() + "/" + wall.getOrientationB());
				}
				GroundObject ground = tile.getGroundObject();
				if (ground != null)
				{
					logObject("ground", beside, at.dx(dx).dy(dy), ground.getId(), ground.getConfig(), renderableText(ground.getRenderable()));
				}
				DecorativeObject decoration = tile.getDecorativeObject();
				if (decoration != null)
				{
					logObject("decoration", beside, at.dx(dx).dy(dy), decoration.getId(), decoration.getConfig(), renderableText(decoration.getRenderable()));
				}
				for (GameObject object : tile.getGameObjects())
				{
					if (object != null && object.getSceneMinLocation().equals(tile.getSceneLocation()))
					{
						logObject("game", beside, at.dx(dx).dy(dy), object.getId(), object.getConfig(), "size " + object.sizeX() + "x" + object.sizeY()
							+ " " + modelText(object));
					}
				}
			}
		}
	}

	private static String renderableText(Renderable renderable)
	{
		Model model = renderable instanceof Model ? (Model) renderable : renderable == null ? null : renderable.getModel();
		return model == null ? "model none" : "faces " + model.getFaceCount() + " by transparency " + facesByTransparency(model);
	}

	/** Why an object might not outline: no model, faces the outline renderer skips, or no clickbox. */
	private static String modelText(GameObject object)
	{
		Renderable renderable = object.getRenderable();
		Model model = renderable instanceof Model ? (Model) renderable : renderable == null ? null : renderable.getModel();
		String clickbox = object.getClickbox() == null ? "none" : object.getClickbox().getBounds().toString();
		if (model == null)
		{
			return "renderable " + (renderable == null ? "none" : renderable.getClass().getSimpleName()) + " model none clickbox " + clickbox;
		}
		byte[] transparencies = model.getFaceTransparencies();
		int[] colours = model.getFaceColors3();
		long seeThrough = java.util.stream.IntStream.range(0, model.getFaceCount())
			.filter(face -> transparencies != null && (transparencies[face] & 0xFF) >= 254).count();
		long undrawn = java.util.stream.IntStream.range(0, model.getFaceCount()).filter(face -> colours != null && colours[face] == -2).count();
		return "faces " + model.getFaceCount() + " see-through " + seeThrough + " undrawn " + undrawn + " clickbox " + clickbox
			+ " by transparency " + facesByTransparency(model);
	}

	/**
	 * Per transparency value (0 solid, 255 invisible): the face count, the height range (y grows downwards, 0 is the
	 * ground) and the horizontal reach from the centre, which tells a model's parts apart.
	 */
	private static Map<Integer, String> facesByTransparency(Model model)
	{
		byte[] transparencies = model.getFaceTransparencies();
		Map<Integer, List<Integer>> faces = java.util.stream.IntStream.range(0, model.getFaceCount()).boxed()
			.collect(Collectors.groupingBy(face -> transparencies == null ? 0 : transparencies[face] & 0xFF, TreeMap::new, Collectors.toList()));
		Map<Integer, String> described = new TreeMap<>();
		faces.forEach((transparency, group) ->
		{
			int[] vertices = group.stream().flatMapToInt(face -> java.util.stream.IntStream.of(model.getFaceIndices1()[face],
				model.getFaceIndices2()[face], model.getFaceIndices3()[face])).toArray();
			IntSummaryStatistics heights = java.util.Arrays.stream(vertices).map(v -> (int) model.getVerticesY()[v]).summaryStatistics();
			int reach = java.util.Arrays.stream(vertices).map(v -> (int) Math.hypot(model.getVerticesX()[v], model.getVerticesZ()[v])).max().orElse(0);
			described.put(transparency, group.size() + " faces, height " + heights.getMin() + ".." + heights.getMax() + ", reach " + reach);
		});
		return described;
	}

	/** Objects without actions are logged only within two tiles of the centre, where scenery may belong to what is outlined. */
	private void logObject(String kind, boolean beside, WorldPoint at, int id, int config, String shape)
	{
		ObjectComposition definition = client.getObjectDefinition(id);
		ObjectComposition shown = definition.getImpostorIds() != null ? definition.getImpostor() : null;
		ObjectComposition named = shown != null ? shown : definition;
		boolean usable = named.getActions() != null && java.util.Arrays.stream(named.getActions()).anyMatch(java.util.Objects::nonNull);
		if (!usable && !beside)
		{
			return;
		}
		log.info("{} object {} {} {} id {} shown {} name '{}' actions {} type {} {}", TAG, kind, at.getX(), at.getY(), id,
			shown == null ? -1 : shown.getId(), (shown != null ? shown : definition).getName(),
			java.util.Arrays.toString((shown != null ? shown : definition).getActions()), config & 0x1F, shape);
	}

	/**
	 * A mocked clue gets no reply from the game, so the act waiting for one never ends: a Sherlock task is marked done
	 * as the game's chat line would, a kill-for-key stage's key counts as carried until the step changes, Uri or a
	 * challenge item counts as arrived. STASH and gear acts end in the game
	 * itself. An act only the step's change ends (a kill, a dig, a talk) is the campaign's Finish, which hands out the
	 * next clue.
	 */
	private void fakeActDone()
	{
		Step step = service(ClueLink.class).getCurrentStep();
		SubStep current = service(StepGuide.class).getCurrent();
		SubStep.Done done = current == null ? null : current.getDone();
		boolean taskLeft = step != null && ClueTypes.SKILL.equals(step.getType())
			&& step.getStages().stream().anyMatch(stage -> stage.getKind() == Stage.Kind.TASK);
		int key = keyToFake(step);
		if (taskLeft)
		{
			completeChallenge();
		}
		else if (key != NO_KEY)
		{
			fakeKey = key;
			log.info("{} act done faked: key {} carried until the step changes", TAG, key);
			return;
		}
		else if (done == SubStep.Done.URI_HERE || done == SubStep.Done.CHALLENGE_ITEM)
		{
			markWatched(done == SubStep.Done.URI_HERE ? "uriTick" : "challengeTick");
		}
		else if (done == SubStep.Done.STEP_CHANGES && campaign != null)
		{
			campaign.finish();
			return;
		}
		else
		{
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "Nothing to fake for " + (done == null ? "this act" : done)
				+ ": the game ends STASH and gear acts, Finish ends the step", null);
			return;
		}
		log.info("{} act done faked: {}", TAG, taskLeft ? "skill challenge completed" : done);
	}

	/** The key the step's kill stage drops, while it isn't carried yet; {@link #NO_KEY} otherwise. */
	private int keyToFake(Step step)
	{
		boolean killFirst = step != null && !step.getStages().isEmpty() && step.getStages().get(0).getKind() == Stage.Kind.KEY;
		int key = !killFirst ? NO_KEY : step.getData().getTargets().stream()
			.filter(target -> target.getKind() == StepIndex.Target.Kind.KEY && target.getKey() > 0)
			.mapToInt(StepIndex.Target::getKey).findFirst().orElse(NO_KEY);
		return service(PlayerModel.class).carriedIds().contains(key) ? NO_KEY : key;
	}

	/** The watcher saw its event this tick. */
	private void markWatched(String tickField)
	{
		try
		{
			java.lang.reflect.Field field = ActWatcher.class.getDeclaredField(tickField);
			field.setAccessible(true);
			field.setInt(clueHelper.getInjector().getInstance(ActWatcher.class), client.getTickCount());
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("ActWatcher has no " + tickField + " any more: update the dev panel's Act done", e);
		}
	}

	/**
	 * The game sends this only to a player carrying the real challenge scroll; a mocked Sherlock clue gets it from here,
	 * so the Clue Scroll plugin marks the task done.
	 */
	private void completeChallenge()
	{
		eventBus.post(new ChatMessage(null, ChatMessageType.GAMEMESSAGE, "", CHALLENGE_COMPLETED, null, 0));
		log.info("{} posted '{}'", TAG, CHALLENGE_COMPLETED);
	}

	@Override
	protected void shutDown()
	{
		harness.stop();
		frameWriter.shutdown();
		campaignFiles.shutdown();
		unregister.forEach(Runnable::run);
		unregister.clear();
	}

	/** Runs after the plugin's priority -1 handler has read the position. */
	@Subscribe(priority = -2)
	public void onGameTick(GameTick tick)
	{
		checkLanding();
		if (fakeKey != NO_KEY)
		{
			FakeCarried.onto(service(PlayerModel.class), Map.of(fakeKey, 1));
		}
		harness.onGameTick();
		savePlayerFrame(service(AvailabilityService.class).getCarried());
		traceLine();
		saveLiveFrame();
		resumeCampaignOnceLoggedIn();
	}

	/**
	 * Mocking or chat on the login screen breaks core's plugins, so the campaign loads a few ticks into the first login.
	 * The mocks read core through Clue Helper's link, which is only set while Clue Helper runs.
	 */
	private void resumeCampaignOnceLoggedIn()
	{
		if (!campaignResumed && client.getGameState() == GameState.LOGGED_IN && pluginManager.isPluginActive(clueHelper)
			&& ++campaignTicks >= AUTO_RUN_AFTER_TICKS)
		{
			campaignResumed = true;
			campaign.resume();
		}
	}

	/** Where the line ends and what it outlines, once per change: what a missing path or outline really was. */
	private void traceLine()
	{
		SceneOverlay overlay = service(SceneOverlay.class);
		SubStep current = service(StepGuide.class).getCurrent();
		List<WorldPoint> line = overlay.getLine();
		String objects = overlay.pathObjectTargets().stream().map(target -> target.getObjectIds() + " " + target.getPath())
			.collect(java.util.stream.Collectors.joining(", "));
		PlanStart start = service(RoutePlanner.class).getStart();
		String now = (current == null ? "no sub-step" : current.getKind() + " " + current.getText())
			+ " | line " + (line.isEmpty() ? "to nothing" : "from " + text(line.get(0)) + " to " + text(line.get(line.size() - 1)))
			+ " | outlined " + (objects.isEmpty() ? "nothing" : objects)
			+ " | guide outlines " + guideOutlines()
			+ " | plan start " + (start == null ? "none" : start.getKind() + (start.getTile() == null ? "" : " " + text(start.getTile())));
		if (!now.equals(lastLineTrace))
		{
			lastLineTrace = now;
			log.info("{} line: {}", TAG, now);
		}
	}

	/** Each object the guide outlines, with its tile and shown name: which Abyss obstacle, and does the line end there. */
	private String guideOutlines()
	{
		List<TileObject> outlined = service(StepGuide.class).getHighlightObjects();
		return outlined.isEmpty() ? "nothing" : outlined.stream()
			.map(object -> object.getId() + " '" + LeftClicks.shownForm(client.getObjectDefinition(object.getId())).getName() + "' at "
				+ text(object.getWorldLocation()))
			.collect(Collectors.joining(", "));
	}

	private void checkLanding()
	{
		Position position = service(PlayerModel.class).getPosition();
		WorldPoint tile = position.getTile();
		if (PositionRules.teleported(lastTile, tile))
		{
			logLanding(lastTile, tile, position.getKind());
		}
		lastTile = tile;
	}

	private void logLanding(WorldPoint from, WorldPoint to, Position.Kind kind)
	{
		StringBuilder line = new StringBuilder(LANDING_TAG).append(" t").append(client.getTickCount()).append(' ')
			.append(text(from)).append(" -> ").append(text(to)).append(" (").append(kind).append(')');
		service(AvailabilityService.class).getCatalog().getTeleports().stream()
			.filter(row -> row.getDestination() != null && row.getDestination().getPlane() == to.getPlane())
			.sorted(Comparator.comparingInt((CatalogRow row) -> row.getDestination().distanceTo2D(to)))
			.map(row -> row.getName() + " [" + row.getCategory() + "] " + text(row.getDestination()) + " d=" + row.getDestination().distanceTo2D(to))
			.distinct()
			.limit(LANDING_CANDIDATES)
			.forEach(candidate -> line.append(" | ").append(candidate));
		log.info(line.toString());
		String name = String.format("%03d-%d-%d-%d.png", ++landingFrameCount, to.getX(), to.getY(), to.getPlane());
		requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, new File(LANDING_FRAMES, name))));
	}

	/** Never a frame of the bank PIN keypad, and none in a perf run. */
	private void requestFrame(Consumer<Image> listener)
	{
		if (!PERF && client.getWidget(InterfaceID.BANKPIN_KEYPAD, 0) == null)
		{
			drawManager.requestNextFrameListener(listener);
		}
	}

	private static String text(WorldPoint tile)
	{
		return tile.getX() + " " + tile.getY() + " " + tile.getPlane();
	}

	private <T extends Plugin> T find(Class<T> type)
	{
		for (Plugin plugin : pluginManager.getPlugins())
		{
			if (type.isInstance(plugin))
			{
				return type.cast(plugin);
			}
		}
		throw new IllegalStateException("no " + type.getSimpleName() + " loaded");
	}

	/** Clue Helper's own instance of one of its singletons. */
	private <T> T service(Class<T> type)
	{
		return clueHelper.getInjector().getInstance(type);
	}

	/** Client thread. Flags this tick in the timeline, with a frame, for the review before a commit to look at first. */
	/** {@code ::ch-burst}: the next {@value #BURST_FRAMES} frames in a row, into the session's marks, to see a flicker. */
	private void captureBurst(int frame)
	{
		if (frame < BURST_FRAMES)
		{
			requestFrame(image ->
			{
				String name = String.format("burst-%02d.png", frame);
				frameWriter.execute(() -> writeFrame(image, new File(MARK_FRAMES, name)));
				clientThread.invokeLater(() -> captureBurst(frame + 1));
			});
		}
	}

	private void markMoment()
	{
		int tick = client.getTickCount();
		timeline.mark();
		requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, new File(MARK_FRAMES, "mark.png"))));
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "Marked tick " + tick + " for review", null);
		}
	}

	/** A faked key counts as carried only until the step changes. */
	private void forgetFakeKey(StepChange change)
	{
		if (change == StepChange.NEW || change == StepChange.CLEARED)
		{
			forgetFakeKey();
		}
	}

	private void forgetFakeKey()
	{
		if (fakeKey != NO_KEY)
		{
			fakeKey = NO_KEY;
			FakeCarried.forget(service(PlayerModel.class));
		}
	}

	private void saveStepFrame(StepChange change, Step step)
	{
		String key = step == null ? "none" : step.getKey().replaceAll("[^a-zA-Z0-9]+", "-");
		String name = String.format("%03d-%s-%s.png", ++stepFrameCount, change.name().toLowerCase(Locale.ROOT),
			key.substring(0, Math.min(key.length(), FRAME_NAME_KEY_CHARS)));
		requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, new File(STEP_FRAMES, name))));
	}

	/** The recorded scenes are test resources for the walk checks. */
	private void onPlanned(Plan plan)
	{
		PlanStart start = service(RoutePlanner.class).getStart();
		LoadedScene scene = start == null || start.getWalk() == null ? null : start.getWalk().getScene();
		if (scene != null && start.getKind() == PlanStart.Kind.SCENE && recordedScenes.size() < MOST_SCENES)
		{
			String name = scene.getBaseX() + "_" + scene.getBaseY() + "_" + start.getTile().getPlane();
			if (recordedScenes.add(name))
			{
				SceneFiles.write(new File(SCENES, name + ".scene.gz"), scene, start.getTile());
				log.info("{} scene {} recorded at {}", TAG, name, text(start.getTile()));
			}
		}
		if (plan.getStepKey() == null || plan.getStepKey().equals(lastPlannedStep))
		{
			return;
		}
		lastPlannedStep = plan.getStepKey();
		String key = plan.getStepKey().replaceAll("[^a-zA-Z0-9]+", "-");
		String name = String.format("%03d-%s.png", ++routeFrameCount, key.substring(0, Math.min(key.length(), FRAME_NAME_KEY_CHARS)));
		requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, new File(ROUTE_FRAMES, name))));
	}

	private void saveLiveFrame()
	{
		SubStep current = service(StepGuide.class).getCurrent();
		if (current == null || client.getTickCount() % LIVE_FRAME_TICKS != 0 || liveFrameCount >= MOST_LIVE_FRAMES)
		{
			return;
		}
		String name = String.format("live-%03d-t%d-%s-game.png", ++liveFrameCount, client.getTickCount(),
			current.getKind().name().toLowerCase(Locale.ROOT));
		requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, new File(GUIDE_FRAMES, name))));
	}

	private void saveGuideFrames()
	{
		SubStep current = service(StepGuide.class).getCurrent();
		String text = current == null ? null : current.getKind() + " " + current.getText();
		if (text == null || text.equals(lastGuideText))
		{
			return;
		}
		lastGuideText = text;
		String name = String.format("%03d-%s", ++guideFrameCount, current.getKind().name().toLowerCase(Locale.ROOT));
		requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, new File(GUIDE_FRAMES, name + "-game.png"))));
	}

	/** After Clue Helper colours the menu: what the guide wanted coloured and what each entry ended up as. */
	@Subscribe(priority = -2)
	public void onMenuOpened(MenuOpened event)
	{
		SubStep current = service(StepGuide.class).getCurrent();
		if (current == null)
		{
			return;
		}
		log.info("{} menu for '{}': option target {} | menu target {}", TAG, current.getText(), service(StepGuide.class).getHighlights().getOptionTarget(),
			service(StepGuide.class).getHighlights().getMenuTarget());
		for (MenuEntry entry : event.getMenuEntries())
		{
			NPC npc = entry.getNpc();
			log.info("{} menu entry '{}' on '{}' type {} id {} npc {}", TAG, entry.getOption(), entry.getTarget(), entry.getType(),
				entry.getIdentifier(), npc == null ? "none" : npc.getId() + " '" + npc.getName() + "'");
		}
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		harness.onVarbitChanged(event);
	}

	@Subscribe
	public void onCommandExecuted(CommandExecuted event)
	{
		harness.onCommandExecuted(event);
		if (event.getCommand().equalsIgnoreCase(MockClues.COMMAND))
		{
			// Commands arrive inside the chat script, and core's clue providers run quest scripts, which can't nest.
			clientThread.invokeLater(() -> mockClues.run(event.getArguments()));
		}
		if (event.getCommand().equalsIgnoreCase(PluginMeter.COMMAND) && meter != null)
		{
			clientThread.invokeLater(() -> meter.command(event.getArguments()));
		}
		if (event.getCommand().equalsIgnoreCase(PerfWatch.COMMAND))
		{
			clientThread.invokeLater(perfWatch::start);
		}
		if (event.getCommand().equalsIgnoreCase(BURST_COMMAND))
		{
			clientThread.invokeLater(() -> captureBurst(0));
		}
	}

	private void savePlayerFrame(AvailabilitySet carried)
	{
		int available = carried.available().size();
		if (available == lastAvailableCount)
		{
			return;
		}
		lastAvailableCount = available;
		String name = String.format("%03d-v%d-available-%d.png", ++playerFrameCount, carried.getSnapshotVersion(), available);
		requestFrame(frame -> frameWriter.execute(() -> writeFrame(frame, new File(PLAYER_FRAMES, name))));
	}

	/**
	 * Into the session's folder beside its timeline, not where the trace named it, so frames of every session are kept:
	 * {@code build/guide/003-act.png} becomes {@code <session>/frames/guide/t1234-003-act.png}.
	 */
	private void writeFrame(Image frame, File named)
	{
		File file = timeline.frameFile(named.getParentFile().getName(), named.getName(), client.getTickCount());
		file.getParentFile().mkdirs();
		writeImage(frame, file, "png");
	}

	private static void writeImage(Image frame, File file, String format)
	{
		BufferedImage image = new BufferedImage(frame.getWidth(null), frame.getHeight(null), BufferedImage.TYPE_INT_RGB);
		Graphics2D g = image.createGraphics();
		g.drawImage(frame, 0, 0, null);
		g.dispose();
		try
		{
			ImageIO.write(image, format, file);
			log.info("{} step frame {}", TAG, file.getAbsolutePath());
		}
		catch (Exception e)
		{
			log.warn("{} step frame {} failed", TAG, file, e);
		}
	}
}
