package com.cluehelper;

import com.cluehelper.player.ClueInHand;
import com.cluehelper.player.PlayerReader;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.campaign.CampaignInGame;
import com.cluehelper.data.BakedFile;
import com.cluehelper.guide.Guide;
import com.cluehelper.guide.GuideInWords;
import com.cluehelper.guide.Recorder;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Fact;
import com.cluehelper.model.HotColdSpot;
import com.cluehelper.model.Step;
import com.cluehelper.model.SubStep;
import com.cluehelper.model.Transport;
import com.cluehelper.route.Route;
import com.cluehelper.route.Routes;
import com.cluehelper.show.BoxCase;
import com.cluehelper.show.MarksInJson;
import com.cluehelper.show.MenuMarks;
import com.cluehelper.show.PickedBox;
import com.cluehelper.show.SceneMarks;
import com.cluehelper.show.TargetFinder;
import com.cluehelper.travel.Transports;
import com.cluehelper.travel.Walks;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.GridLayout;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Field;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import lombok.Value;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.ObjectComposition;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.RuneScapeProfileType;
import net.runelite.client.game.ItemManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Text;

@PluginDescriptor(
	name = "Clue Helper development panel",
	description = "Shows what each part of Clue Helper has built so far"
)
public class DevPanelPlugin extends Plugin
{
	private static final String MAIN_PLUGIN_LINE = "Clue Helper";
	private static final String WORLD_LINE = "World";
	private static final String TILE_LINE = "Tile";
	private static final String AREA_LINE = "In the area of";
	private static final String CLUE_LINE = "Clue in hand";
	private static final String STEP_LACKS_LINE = "Its step lacks";
	private static final String PROGRAM_LINE = "Its program";
	private static final String BOX_LINE = "The guide shows";
	private static final String GUIDE_LIST_LINE = "The guide's list";
	private static final String TARGET_LINE = "Its click";
	private static final String MOCK_CLUE_FIELD = "Mock clue";
	private static final String WALK_OVERLAY_ON = "on";
	private static final long NANOS_PER_MILLI = 1_000_000;
	private static final String MOCK_CLUE_LINE = "Mock clue is";
	// After the plugin under test has asked for the clue, so the panel shows what it knows in the same tick.
	private static final float AFTER_THE_MAIN_PLUGIN = -5;
	private static final String REMEMBER_FIELD = "Remember";
	private static final String REMEMBER_HINT = "name value life, as: test charges 5 FOR_GOOD";
	private static final String RECORDING_LINE = "Recording";
	private static final String BOX_PICKER = "Box";
	private static final String HIGHLIGHT_PICKER = "Highlight";
	private static final BoxCase WHAT_THE_GUIDE_HOLDS = new BoxCase("What the guide holds", null);
	private static final int LAST_IN_SIDEBAR = Integer.MAX_VALUE;
	private static final long NANOS_PER_MICRO = 1_000;
	private static final String[] SIDEBAR_ICON_ROWS = {
		"................",
		"................",
		"....#######.....",
		"...#########....",
		"...###...###....",
		".........###....",
		"........####....",
		".......####.....",
		"......####......",
		".....####.......",
		"....####........",
		"...####.........",
		"...#########....",
		"...#########....",
		"................",
		"................",
	};

	private static final String[] CAMPAIGN_ICON_ROWS = {
		"................",
		"................",
		"......#####.....",
		"....#########...",
		"...####...####..",
		"...###.....##...",
		"..###...........",
		"..###...........",
		"..###...........",
		"..###...........",
		"...###.....##...",
		"...####...####..",
		"....#########...",
		"......#####.....",
		"................",
		"................",
	};

	private static final Map<Integer, String> VARP_NAMES = Stream.of(VarPlayerID.class.getFields())
		.filter(field -> field.getType() == int.class)
		.collect(Collectors.toMap(field -> {
			try
			{
				return field.getInt(null);
			}
			catch (IllegalAccessException notPublic)
			{
				throw new IllegalStateException("VarPlayerID's constant " + field.getName() + " cannot be read", notPublic);
			}
		}, Field::getName, (first, second) -> first + "/" + second));

	private long slowestJudgingMicros;
	private PlayerState stateLastTick;
	private String boxLastTick;
	private final Map<String, Integer> changedTicksByPart = new ConcurrentSkipListMap<>();

	@Inject
	private Client client;

	private String marksLastLogged = "null";
	private String sceneLastLogged = "";

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private PluginManager pluginManager;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private PickedBox pickedBox;

	@Inject
	private MarkTool markTool;

	@Inject
	private ClueInHandOverlay clueInHandOverlay;

	@Inject
	private DeathScreenOverlay deathScreenOverlay;

	@Inject
	private WalkCostOverlay walkCostOverlay;

	@Inject
	private MockClue mockClue;

	@Inject
	private CampaignInGame campaign;

	@Inject
	private ConditionInWords conditionInWords;

	@Inject
	private RouteLines routeLines;

	@Inject
	private EventBus eventBus;

	@Inject
	private BakedFile bakedFile;

	@Inject
	private ScheduledExecutorService executor;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ItemManager itemManager;

	private volatile List<Step> steps = List.of();
	private volatile List<HotColdSpot> hotColdSpots = List.of();
	private volatile List<ExampleCondition> exampleConditions = List.of();

	private volatile List<Fact> facts = List.of();
	private volatile Set<Integer> itemsTheBakedDataNames = Set.of();
	private static final Map<Remembered.Storage, String> STORAGE_LINES = Map.of(Remembered.Storage.BANK, "Bank",
		Remembered.Storage.GROUP_STORAGE, "Group storage", Remembered.Storage.HUNTSMANS_KIT, "Huntsman's kit");
	private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

	private static final Path PANEL_FILE = Path.of("build", "dev-panel.txt");
	private static final Path CLOSED_ROWS_FILE = Path.of("build", "dev-closed-rows.tsv");
	private static final Path GAME_LOG = Path.of("build", "dev-game-log.txt");
	private static final int TICKS_BETWEEN_PANEL_FILES = 5;
	private static final String BETWEEN_A_CHANGE_AND_ITS_SPELL = ", then ";
	private static final int SPELLS_NAMED_A_CHANGE = 3;

	private DevPanel panel;
	private NavigationButton navigationButton;
	private NavigationButton campaignButton;

	@Override
	protected void startUp()
	{
		panel = new DevPanel();
		navigationButton = NavigationButton.builder()
			.tooltip("Clue Helper development")
			.icon(sidebarIcon(SIDEBAR_ICON_ROWS))
			.priority(LAST_IN_SIDEBAR)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navigationButton);
		showWhetherMainPluginIsOn();
		panel.show(WORLD_LINE, worldLine(client.getGameState()));
		panel.addPicker(BOX_PICKER, boxesToPick(), picked -> pickedBox.show(picked == WHAT_THE_GUIDE_HOLDS ? null : picked, mainPlugin().getInjector().getInstance(Guide.class)));
		eventBus.register(pickedBox);
		recorder().start(pickedBox::isACasePicked);
		campaignButton = NavigationButton.builder()
			.tooltip("Clue Helper campaign")
			.icon(sidebarIcon(CAMPAIGN_ICON_ROWS))
			.priority(LAST_IN_SIDEBAR)
			.panel(campaign.start(mainPlugin().getInjector(), () -> clientToolbar.openPanel(campaignButton)))
			.build();
		clientToolbar.addNavigation(campaignButton);
		panel.addButton("Record, or stop recording", () -> recorder().turnOnOrOff());
		panel.addPicker(HIGHLIGHT_PICKER, MarkCase.values(), markTool::pick);
		panel.addPicker("Drawn on", MarkTool.DrawnOn.values(), markTool::pick);
		panel.addButton("Capture every mark", markTool::captureEveryMark);
		panel.addButton("Time every mark, about 95 seconds", markTool::timeEveryMark);
		markTool.start(mainPlugin().getInjector().getInstance(TargetFinder.class), mainPlugin().getInjector().getInstance(SceneMarks.class),
			mainPlugin().getInjector().getInstance(MenuMarks.class));
		overlayManager.add(clueInHandOverlay);
		overlayManager.add(walkCostOverlay);
		overlayManager.add(deathScreenOverlay);
		eventBus.register(mockClue);
		panel.addPicker("Walk overlay", new String[]{"off", WALK_OVERLAY_ON}, picked -> walkCostOverlay.draw(WALK_OVERLAY_ON.equals(picked)));
		panel.addField(MOCK_CLUE_FIELD, this::setMockClue);
		panel.addField(REMEMBER_FIELD, this::remember);
		panel.addField("Refuse a row of the route", typed -> routeLines.refuse(mainPlugin().getInjector(), typed, panel::show));
		panel.addButton("Refuse the move for now", () -> routeLines.refuseTheMoveForNow(mainPlugin().getInjector(), panel::show));
		panel.addButton("Reset the route's counts", () ->
		{
			routeLines.resetCounts();
			changedTicksByPart.clear();
		});
		routeLines.listen(this::appendToTheGameLog);
		// Off the Swing thread and the client thread, as the plugin will read its own baked files.
		executor.execute(() ->
		{
			steps = bakedFile.load("steps", Step.class);
			hotColdSpots = bakedFile.load("hot-cold-spots", HotColdSpot.class);
			exampleConditions = bakedFile.load("example-conditions", ExampleCondition.class);
			facts = bakedFile.load("facts", Fact.class);
			itemsTheBakedDataNames = itemsTheBakedDataNames();
			markTool.loadTheRows();
			panel.show("Map", MapLines.timedRead());
			panel.show("Tables", timedReadOfTheTables());
		});
	}

	@Override
	protected void shutDown()
	{
		eventBus.unregister(pickedBox);
		markTool.stop();
		campaign.stop();
		clientToolbar.removeNavigation(campaignButton);
		recorder().stop();
		overlayManager.remove(clueInHandOverlay);
		overlayManager.remove(walkCostOverlay);
		overlayManager.remove(deathScreenOverlay);
		eventBus.unregister(mockClue);
		routeLines.stopListening();
		clientToolbar.removeNavigation(navigationButton);
	}

	@Subscribe
	public void onPluginChanged(PluginChanged event)
	{
		if (event.getPlugin() instanceof ClueHelperPlugin)
		{
			showWhetherMainPluginIsOn();
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		panel.show(WORLD_LINE, worldLine(event.getGameState()));
		appendToTheGameLog("STATE\t" + event.getGameState());
	}

	@Subscribe(priority = AFTER_THE_MAIN_PLUGIN)
	public void onGameTick(GameTick event)
	{
		Optional<PlayerState> state = mainPlugin().getInjector().getInstance(PlayerReader.class).state();
		state.ifPresent(this::showState);
		state.ifPresent(this::showStorages);
		state.ifPresent(this::showWhatChangedSinceLastTick);
		state.ifPresent(this::showUsableTransports);
		state.ifPresent(this::showWhatToShowOnce);
		logTheSceneWhenItChanges();
		List<Step> stepsOfTheClueInHand = mainPlugin().getInjector().getInstance(ClueInHand.class).steps();
		panel.show(CLUE_LINE, stepsOfTheClueInHand.isEmpty() ? "none"
			: stepsOfTheClueInHand.stream().map(Step::getKey).collect(Collectors.joining(", ")));
		panel.show(STEP_LACKS_LINE, state.map(known -> whatTheStepsLack(stepsOfTheClueInHand, known)).orElse("not known yet"));
		panel.show(PROGRAM_LINE, state.map(known -> programsOf(stepsOfTheClueInHand, known)).orElse("not known yet"));
		clueInHandOverlay.show(stepsOfTheClueInHand);
		showTheGuide(stepsOfTheClueInHand.stream().findFirst().orElse(null), state);
		panel.show(RECORDING_LINE, recorder().inWords());
		markTool.show(panel::show);
		logTheMarksWhenTheyChange();
		routeLines.follow(mainPlugin().getInjector(), panel::show, this::appendToTheGameLog);
		panel.show("Death screen", deathScreenOverlay.follow(mainPlugin().getInjector(), this::appendToTheGameLog));
		state.ifPresent(known ->
		{
			walkCostOverlay.show(stepsOfTheClueInHand, mainPlugin().getInjector().getInstance(Walks.class),
				mainPlugin().getInjector().getInstance(Transports.class), known,
				mainPlugin().getInjector().getInstance(ClueHelperConfig.class).allowedSpellbookChanges());
			panel.show("Flood", walkCostOverlay.line(known.getTile()));
			panel.show("Walk", walkCostOverlay.walkLine(known.getTile()));
			panel.show("Rows", walkCostOverlay.rowsLine());
			panel.show("Floods", walkCostOverlay.floodTimesLine());
			panel.show("Walk overlay's frames", walkCostOverlay.framesLine());
			panel.show("Course", walkCostOverlay.courseLine(known.getTile()));
			panel.show("Ticks since stood still", walkCostOverlay.ticksSinceStoodStillLine(known.getTile()));
		});
		if (client.getTickCount() % TICKS_BETWEEN_PANEL_FILES == 0)
		{
			String lines = panel.textByName.entrySet().stream()
				.map(line -> line.getKey() + "\t" + line.getValue())
				.collect(Collectors.joining("\n"));
			write(PANEL_FILE, lines, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
			state.ifPresent(known -> write(CLOSED_ROWS_FILE, closedRowsWithWhatEachLacks(known),
				StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING));
		}
	}

	/** A line for every closed row and what the player lacks for it, with how many rows share both. */
	private String closedRowsWithWhatEachLacks(PlayerState state)
	{
		Evaluator evaluator = mainPlugin().getInjector().getInstance(Evaluator.class);
		Map<String, Long> countByRowAndLack = walkCostOverlay.closedRows().stream()
			.collect(Collectors.groupingBy(row -> row.getName() + "\t" + evaluator.missing(row.getNeeds(), state)
				.map(lack -> lack.toString().replaceAll("\\w+=null(, )?", ""))
				.orElse("nothing"), TreeMap::new, Collectors.counting()));
		return countByRowAndLack.entrySet().stream()
			.map(rowAndLack -> rowAndLack.getValue() + "\t" + rowAndLack.getKey())
			.collect(Collectors.joining("\n"));
	}

	/** What the box is to show, and the list it is taken from. Another box than last tick is a line of the game log too. */
	private void showTheGuide(Step step, Optional<PlayerState> state)
	{
		Guide guide = mainPlugin().getInjector().getInstance(Guide.class);
		Route route = mainPlugin().getInjector().getInstance(Routes.class).getAnswer().getRoute();
		IntFunction<String> nameOfItem = item -> itemManager.getItemComposition(item).getName();
		String box = GuideInWords.of(guide.getShown(), nameOfItem, conditionInWords::of);
		panel.show(BOX_LINE, box);
		panel.show(TARGET_LINE, GuideInWords.targetOf(guide.getShown(), nameOfItem, this::nameOfObjectShown,
			npc -> client.getNpcDefinition(npc).getName()));
		panel.show(GUIDE_LIST_LINE, route == null || state.isEmpty() ? "no route"
			: GuideInWords.listOf(guide, step, state.get(), route, nameOfItem));
		if (!box.equals(boxLastTick))
		{
			boxLastTick = box;
			appendToTheGameLog("GUIDE\t" + box);
		}
	}

	/** An object a var gives another form has its name on the form. */
	private String nameOfObjectShown(int object)
	{
		ObjectComposition composition = client.getObjectDefinition(object);
		ObjectComposition shown = composition.getImpostorIds() == null ? composition : composition.getImpostor();
		return shown == null ? composition.getName() : shown.getName();
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		appendToTheGameLog(event.getType() + "\t" + event.getMessage());
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		appendToTheGameLog("CLICK\t" + event.getMenuOption() + "\t" + event.getMenuTarget());
	}

	/** What the game said and what was clicked, for reading a test in the client back without the player copying it. */
	private void appendToTheGameLog(String line)
	{
		write(GAME_LOG, client.getTickCount() + "\t" + line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
	}

	private static void write(Path file, String text, StandardOpenOption... how)
	{
		try
		{
			Files.createDirectories(file.getParent());
			Files.writeString(file, text, how);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(file + " cannot be written", e);
		}
	}

	/**
	 * Counts, over the ticks since the counts were reset, each part of the player state that differs from the tick
	 * before, the tile and the two parts the state's equality leaves out apart: what makes the plugin judge again.
	 */
	private void showWhatChangedSinceLastTick(PlayerState state)
	{
		if (stateLastTick != null)
		{
			List<String> changed = new ArrayList<>();
			Map<String, Function<PlayerState, Object>> parts = Map.ofEntries(
				Map.entry("carried", PlayerState::getCarried), Map.entry("worn", PlayerState::getWorn),
				Map.entry("worn by slot", PlayerState::getWornBySlot), Map.entry("free slots", PlayerState::getFreeInventorySlots),
				Map.entry("total level", PlayerState::getTotalLevel), Map.entry("combat level", PlayerState::getCombatLevel),
				Map.entry("started quests", PlayerState::getStartedQuests), Map.entry("finished quests", PlayerState::getFinishedQuests),
				Map.entry("members' world", PlayerState::isMembersWorld), Map.entry("minute", PlayerState::getMinuteNow),
				Map.entry("seen now", PlayerState::getSeenNow), Map.entry("in an instance", PlayerState::isInInstance),
				Map.entry("aboard a boat", PlayerState::isAboardBoat), Map.entry("stored", PlayerState::getStored),
				Map.entry("pouch runes", PlayerState::getPouchRunes));
			parts.forEach((name, part) ->
			{
				if (!Objects.equals(part.apply(state), part.apply(stateLastTick)))
				{
					changed.add(name);
				}
			});
			for (Skill skill : Skill.values())
			{
				if (state.level(skill) != stateLastTick.level(skill) || state.boostedLevel(skill) != stateLastTick.boostedLevel(skill))
				{
					changed.add("level " + skill.getName());
				}
			}
			for (int varp = 0; varp < client.getVarps().length; varp++)
			{
				if (state.varp(varp) != stateLastTick.varp(varp))
				{
					changed.add("varp " + varp + " " + VARP_NAMES.getOrDefault(varp, ""));
				}
			}
			Set<String> rememberedNames = new HashSet<>(state.getRemembered().keySet());
			rememberedNames.addAll(stateLastTick.getRemembered().keySet());
			rememberedNames.stream()
				.filter(name -> !Objects.equals(state.getRemembered().get(name), stateLastTick.getRemembered().get(name)))
				.forEach(name -> changed.add("remembered " + name));
			changed.forEach(name -> changedTicksByPart.merge(name, 1, Integer::sum));
		}
		stateLastTick = state;
		panel.show("Changed since the last tick", changedTicksByPart.entrySet().stream()
			.sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
			.limit(12)
			.map(part -> part.getKey() + ": " + part.getValue() + " ticks")
			.collect(Collectors.joining("; ")));
	}

	private void showState(PlayerState state)
	{
		WorldPoint tile = state.getTile();
		panel.show(TILE_LINE, tile.getX() + " " + tile.getY() + " " + tile.getPlane()
			+ (state.isInInstance() ? ", in an instance" : "") + (state.isAboardBoat() ? ", aboard a boat" : ""));
		panel.show(AREA_LINE, areaLine(tile));
		panel.show("Tile on the map", MapLines.tileLine(mainPlugin().getInjector().getInstance(Walks.class), tile));
		panel.show("Carried", itemsLine(state.getCarried()) + "; " + state.getFreeInventorySlots() + " slots free");
		panel.show("Worn", itemsLine(state.getWorn()));
		panel.show("Worn by slot", state.getWornBySlot().toString());
		panel.show("Levels a boost changed", boostedLevelsLine(state));
		panel.show("Total level", String.valueOf(state.getTotalLevel()));
		panel.show("Combat level", String.valueOf(state.getCombatLevel()));
		panel.show("Wilderness level", wildernessLine(state));
		panel.show("Spellbook", String.valueOf(state.varbit(VarbitID.SPELLBOOK)));
		panel.show("Quests", state.getFinishedQuests().size() + " finished, "
			+ state.getStartedQuests().size() + " started");
		panel.show("Quest points", state.varp(VarPlayerID.QP) + " of " + state.varbit(VarbitID.QP_MAX));
		panel.show("Camulet charge", String.valueOf(state.varbit(VarbitID.ENAKH_CAMULET_CHARGE)));
		panel.show("Music cape status", String.valueOf(state.varbit(VarbitID.MUSIC_CAPE_STATUS)));
		panel.show("Members' world", state.isMembersWorld() ? "yes" : "no");
		panel.show("Minute now", String.valueOf(state.getMinuteNow()));
		panel.show("Seen now", state.getSeenNow().toString());
		panel.show("Remembered", new TreeMap<>(state.getRemembered()).toString());
		panel.show("House", houseLine(state));
		panel.show("Ticks since login", String.valueOf(state.getTicksSinceLogin()));
		Evaluator evaluator = mainPlugin().getInjector().getInstance(Evaluator.class);
		for (ExampleCondition example : exampleConditions)
		{
			panel.show(example.getName(), evaluator.missing(example.getCondition(), state)
				.map(missing -> "missing: " + conditionInWords.of(missing))
				.orElse("holds"));
		}
	}

	private void logTheMarksWhenTheyChange()
	{
		String marks = String.valueOf(mainPlugin().getInjector().getInstance(MarksInJson.class).now());
		if (!marks.equals(marksLastLogged))
		{
			marksLastLogged = marks;
			appendToTheGameLog("MARKS\t" + marks);
		}
	}

	/** Logs, each time it changes, whether the scene is an instance, its house exits and how many objects it holds. */
	private void logTheSceneWhenItChanges()
	{
		String scene = "instance " + client.getTopLevelWorldView().isInstance() + ", house exits " + houseExitsInTheScene()
			+ ", objects " + Stream.of(client.getTopLevelWorldView().getScene().getTiles()).flatMap(Stream::of)
			.flatMap(Stream::of).filter(Objects::nonNull).mapToLong(tile -> Stream.of(tile.getGameObjects())
				.filter(Objects::nonNull).count()).sum();
		if (!scene.equals(sceneLastLogged))
		{
			sceneLastLogged = scene;
			appendToTheGameLog("SCENE\t" + scene);
		}
	}

	private long houseExitsInTheScene()
	{
		return Stream.of(client.getTopLevelWorldView().getScene().getTiles())
			.flatMap(Stream::of)
			.flatMap(Stream::of)
			.filter(Objects::nonNull)
			.flatMap(tile -> Stream.of(tile.getGameObjects()))
			.filter(object -> object != null
				&& (object.getId() == ObjectID.POH_EXIT_PORTAL || object.getId() == ObjectID.POH_EXIT_PORTAL_WILDERNESS))
			.count();
	}

	/** The pieces of the player's own house as last seen inside it, each with how long ago that last changed. */
	private String houseLine(PlayerState state)
	{
		List<Fact> learned = facts.stream()
			.filter(fact -> fact.getKind() == Fact.Kind.HOUSE_PIECE && state.getRemembered().containsKey(fact.getName()))
			.collect(Collectors.toList());
		if (learned.isEmpty())
		{
			return "not seen";
		}
		List<String> has = learned.stream()
			.filter(piece -> state.getRemembered().get(piece.getName()).getValue() > 0)
			.map(piece -> piece.getName() + " (" + walkLine(state, piece) + (state.getMinuteNow()
				- state.getRemembered().get(piece.getName()).getMinuteLastSeen()) + " min ago)")
			.collect(Collectors.toList());
		return "has " + has.size() + " of " + learned.size() + ": " + String.join(", ", has);
	}

	private static String walkLine(PlayerState state, Fact piece)
	{
		Remembered.Value walk = state.getRemembered().get(Fact.walkTo(piece.getName()));
		return walk == null ? "no walk, " : "walk " + walk.getValue() + " ticks, ";
	}

	/** When each storage was last sent, how many kinds it holds, and those of them a baked row or step names. */
	private void showStorages(PlayerState state)
	{
		Evaluator evaluator = mainPlugin().getInjector().getInstance(Evaluator.class);
		STORAGE_LINES.forEach((storage, line) -> panel.show(line, storageLine(state, storage, evaluator)));
		panel.show("Rune pouch", itemsLine(state.getPouchRunes()));
	}

	private String storageLine(PlayerState state, Remembered.Storage storage, Evaluator evaluator)
	{
		if (!evaluator.hasStorage(state, storage))
		{
			return "none on this kind of account";
		}
		Remembered.Seen seen = state.getStored().get(storage);
		if (seen == null)
		{
			return "not seen";
		}
		Map<Integer, Integer> named = seen.getItems().entrySet().stream()
			.filter(item -> itemsTheBakedDataNames.contains(item.getKey()))
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, Integer::sum, TreeMap::new));
		return "seen " + CLOCK.format(Instant.ofEpochSecond(seen.getMinuteLastSeen() * 60))
			+ " (" + (state.getMinuteNow() - seen.getMinuteLastSeen()) + " min ago), " + seen.getItems().size()
			+ " kinds; " + named.size() + " a row or step names: " + itemsLine(named);
	}

	private Set<Integer> itemsTheBakedDataNames()
	{
		Stream<Transport> rows = Stream.concat(bakedFile.load("transports", Transport.class).stream(),
			bakedFile.load("crossings", Transport.class).stream());
		Stream<Condition> conditions = Stream.concat(
			rows.flatMap(row -> Stream.concat(Stream.of(row.getNeeds()),
				row.getUsesUp() == null ? Stream.empty() : row.getUsesUp().stream().map(has -> Condition.builder().has(has).build()))),
			steps.stream().map(Step::getNeeds));
		return conditions.flatMap(DevPanelPlugin::itemsNamedIn).collect(Collectors.toUnmodifiableSet());
	}

	public static Stream<Integer> itemsNamedIn(Condition condition)
	{
		if (condition == null)
		{
			return Stream.empty();
		}
		Stream<Integer> own = Stream.concat(
			condition.getHas() == null ? Stream.empty() : condition.getHas().getItems().stream(),
			condition.getWears() == null ? Stream.empty() : condition.getWears().getItems().stream());
		Stream<Condition> parts = Stream.of(condition.getAll(), condition.getAny(), condition.getNone())
			.filter(Objects::nonNull)
			.flatMap(List::stream);
		return Stream.concat(own, parts.flatMap(DevPanelPlugin::itemsNamedIn));
	}

	private void showUsableTransports(PlayerState state)
	{
		long before = System.nanoTime();
		List<Transports.Usable> usable = mainPlugin().getInjector().getInstance(Transports.class)
			.usable(state, mainPlugin().getInjector().getInstance(ClueHelperConfig.class).allowedSpellbookChanges());
		long micros = (System.nanoTime() - before) / NANOS_PER_MICRO;
		slowestJudgingMicros = Math.max(slowestJudgingMicros, micros);
		panel.show("Judging every transport", micros + " µs this tick, " + slowestJudgingMicros + " µs at the slowest");
		int levelHere = mainPlugin().getInjector().getInstance(Evaluator.class).wildernessLevelOf(state.getTile());
		panel.show("Teleports usable", namesOf(usable, use -> use.getTransport().getStart() == null && use.isOnPlayersSpellbook()
			&& !isAfterAChange(use.getTransport()) && use.getWildernessAtMost() >= levelHere));
		panel.show("Teleports after a spellbook change", spellsByChange(usable));
		panel.show("Teleports after a walk out", namesOf(usable, use -> use.getTransport().getStart() == null
			&& !isAfterAChange(use.getTransport()) && use.getWildernessAtMost() < levelHere));
		panel.show("Teleports on another spellbook", namesOf(usable, use -> !use.isOnPlayersSpellbook()));
		panel.show("Rides from this tile", namesOf(usable, use -> use.getTransport().getStart() != null
			&& use.getTransport().getStart().contains(state.getTile())));
	}

	/** What the player can do once so that the plugin knows a thing it does not know yet, for the items the player has. */
	private void showWhatToShowOnce(PlayerState state)
	{
		Map<Condition, Guide.NeedInWords> needsInWords = mainPlugin().getInjector().getInstance(Guide.class).getNeedsInWords();
		List<String> toShow = facts.stream()
			.filter(fact -> needsInWords.containsKey(neededAs(fact)) && !state.getSeenNow().contains(fact.getName())
				&& !state.getRemembered().containsKey(fact.getName()))
			.filter(fact -> fact.getItems().isEmpty() || fact.getItems().stream()
				.anyMatch(item -> state.getCarried().containsKey(item) || state.getWorn().containsKey(item)))
			.map(fact -> fact.getName() + ": " + needsInWords.get(neededAs(fact)).getWords())
			.collect(Collectors.toList());
		panel.show("To show once, or missing", toShow.size() + ": " + String.join(" ", toShow));
	}

	private static Condition neededAs(Fact fact)
	{
		return Condition.builder().fact(fact.getName()).build();
	}

	private static boolean isAfterAChange(Transport transport)
	{
		return transport.getName().contains(BETWEEN_A_CHANGE_AND_ITS_SPELL);
	}

	/** Each change of spellbook once, with how many spells it opens and the first few. */
	private static String spellsByChange(List<Transports.Usable> usable)
	{
		Map<String, List<String>> spellsByChange = usable.stream()
			.map(Transports.Usable::getTransport)
			.filter(transport -> transport.getStart() == null && isAfterAChange(transport))
			.map(transport -> transport.getName().split(BETWEEN_A_CHANGE_AND_ITS_SPELL, 2))
			.collect(Collectors.groupingBy(change -> change[0], TreeMap::new, Collectors.mapping(change -> change[1], Collectors.toList())));
		return spellsByChange.isEmpty() ? "0" : spellsByChange.entrySet().stream()
			.map(change -> change.getKey() + ": " + change.getValue().size() + (change.getValue().size() == 1 ? " spell, " : " spells, as ")
				+ change.getValue().stream().limit(SPELLS_NAMED_A_CHANGE).collect(Collectors.joining(", ")))
			.collect(Collectors.joining("; "));
	}

	private static String namesOf(List<Transports.Usable> usable, Predicate<Transports.Usable> shown)
	{
		List<String> names = usable.stream()
			.filter(shown)
			.map(Transports.Usable::getTransport)
			.map(transport -> transport.getDestination() == null ? transport.getName()
				: transport.getName() + " to " + transport.getDestination())
			.distinct()
			.collect(Collectors.toList());
		return names.size() + ": " + String.join(", ", names);
	}

	/** The level the evaluator works out for the player's tile, beside what the game says of it. */
	private String wildernessLine(PlayerState state)
	{
		Widget counter = client.getWidget(InterfaceID.PvpIcons.WILDERNESSLEVEL);
		return mainPlugin().getInjector().getInstance(Evaluator.class).wildernessLevelOf(state.getTile()) + " by the formula; the game says "
			+ (state.varbit(VarbitID.INSIDE_WILDERNESS) == 0 ? "outside" : "inside") + ", and its counter shows "
			+ (counter == null || counter.isHidden() ? "nothing" : Text.removeTags(counter.getText()));
	}

	private String whatTheStepsLack(List<Step> stepsOfTheClueInHand, PlayerState state)
	{
		Evaluator evaluator = mainPlugin().getInjector().getInstance(Evaluator.class);
		return stepsOfTheClueInHand.isEmpty() ? "no clue in hand" : stepsOfTheClueInHand.stream()
			.map(step -> step.getNeeds() == null ? "asks nothing" : evaluator.missing(step.getNeeds(), state)
				.map(conditionInWords::of)
				.orElse("nothing"))
			.collect(Collectors.joining("; "));
	}

	private String programsOf(List<Step> stepsOfTheClueInHand, PlayerState state)
	{
		return stepsOfTheClueInHand.isEmpty() ? "no clue in hand" : stepsOfTheClueInHand.stream()
			.map(step -> step.getProgram() == null ? "none yet" : Stream.concat(
					Stream.ofNullable(step.getParts()).flatMap(List::stream).map(Step.Part::getProgram).filter(Objects::nonNull).flatMap(List::stream),
					step.getProgram().stream())
				.map(subStep -> subStep.getLine() + " (" + whetherDone(subStep, state) + ")")
				.collect(Collectors.joining(", then ")))
			.collect(Collectors.joining("; "));
	}

	private String whetherDone(SubStep subStep, PlayerState state)
	{
		if (subStep.getDoneWhen() == null)
		{
			return "done when the step is gone";
		}
		Evaluator evaluator = mainPlugin().getInjector().getInstance(Evaluator.class);
		return evaluator.holds(subStep.getDoneWhen(), state) ? "done" : "not done";
	}

	/** Reads the two baked tables of rows once more, to time it: the plugin's own read has passed when the panel starts. */
	private String timedReadOfTheTables()
	{
		List<String> read = new ArrayList<>();
		for (String table : List.of("transports", "crossings"))
		{
			long before = System.nanoTime();
			int rows = bakedFile.load(table, Transport.class).size();
			read.add(table + ": " + rows + " rows in " + (System.nanoTime() - before) / NANOS_PER_MILLI + " ms");
		}
		return String.join("; ", read);
	}

	private String itemsLine(Map<Integer, Integer> amounts)
	{
		String items = amounts.entrySet().stream()
			.map(item -> item.getValue() + " " + itemManager.getItemComposition(item.getKey()).getName())
			.collect(Collectors.joining(", "));
		return items.isEmpty() ? "nothing" : items;
	}

	private String boostedLevelsLine(PlayerState state)
	{
		String levels = Stream.of(Skill.values())
			.filter(skill -> state.boostedLevel(skill) != state.level(skill))
			.map(skill -> skill.getName() + " " + state.boostedLevel(skill) + " of " + state.level(skill))
			.collect(Collectors.joining(", "));
		return levels.isEmpty() ? "none" : levels;
	}

	private void remember(String typed)
	{
		String[] words = typed.trim().split(" ");
		if (words.length < 3)
		{
			panel.show(REMEMBER_FIELD + " takes", REMEMBER_HINT);
			return;
		}
		String name = String.join(" ", List.of(words).subList(0, words.length - 2));
		int value = Integer.parseInt(words[words.length - 2]);
		Remembered.Life life = Remembered.Life.valueOf(words[words.length - 1]);
		Remembered remembered = mainPlugin().getInjector().getInstance(Remembered.class);
		clientThread.invoke(() -> remembered.learn(name, value, life));
	}

	private void setMockClue(String key)
	{
		Set<String> stepKeys = steps.stream().map(Step::getKey).collect(Collectors.toSet());
		boolean set = mockClue.set(key.trim(), stepKeys);
		panel.show(MOCK_CLUE_LINE, set ? "set" : key.isBlank() ? "not set" : "no step has this key");
	}

	private static BoxCase[] boxesToPick()
	{
		return Stream.concat(Stream.of(WHAT_THE_GUIDE_HOLDS), BoxCase.all().stream()).toArray(BoxCase[]::new);
	}

	private void showWhetherMainPluginIsOn()
	{
		panel.show(MAIN_PLUGIN_LINE, pluginManager.isPluginActive(mainPlugin()) ? "on" : "off");
	}

	private String worldLine(GameState state)
	{
		if (state != GameState.LOGGED_IN)
		{
			return "not logged in";
		}
		return RuneScapeProfileType.getCurrent(client) != RuneScapeProfileType.STANDARD ? "special, the plugin stays off" : "normal";
	}

	private String areaLine(WorldPoint tile)
	{
		Stream<String> stepKeys = steps.stream()
			.filter(step -> step.getArea() != null && step.getArea().contains(tile))
			.map(Step::getKey);
		Stream<String> spotNames = hotColdSpots.stream()
			.filter(spot -> spot.getArea().contains(tile))
			.map(HotColdSpot::getName);
		String names = Stream.concat(stepKeys, spotNames).collect(Collectors.joining(", "));
		return names.isEmpty() ? "none" : names;
	}

	private Recorder recorder()
	{
		return mainPlugin().getInjector().getInstance(Recorder.class);
	}

	private ClueHelperPlugin mainPlugin()
	{
		return pluginManager.getPlugins().stream()
			.filter(ClueHelperPlugin.class::isInstance)
			.map(ClueHelperPlugin.class::cast)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("ClueHelperPlugin is not loaded"));
	}

	private static BufferedImage sidebarIcon(String[] rows)
	{
		BufferedImage icon = new BufferedImage(
			rows[0].length(), rows.length, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < icon.getHeight(); y++)
		{
			for (int x = 0; x < icon.getWidth(); x++)
			{
				if (rows[y].charAt(x) == '#')
				{
					icon.setRGB(x, y, ColorScheme.BRAND_ORANGE.getRGB());
				}
			}
		}
		return icon;
	}

	@Value
	private static class ExampleCondition
	{
		String name;
		String written;
		Condition condition;
	}

	private static final class DevPanel extends PluginPanel
	{
		private static final int EDGE = 8;
		private static final int GAP_BETWEEN_LINES = 4;

		private final Map<String, JLabel> valueByName = new HashMap<>();
		private final Map<String, String> textByName = new ConcurrentSkipListMap<>();

		private DevPanel()
		{
			setLayout(new GridLayout(0, 1, 0, GAP_BETWEEN_LINES));
			setBorder(new EmptyBorder(EDGE, EDGE, EDGE, EDGE));
			setBackground(ColorScheme.DARK_GRAY_COLOR);
		}

		// Callers may be on any thread: the line is set on the Swing thread.
		private void show(String name, String value)
		{
			textByName.put(name, value);
			SwingUtilities.invokeLater(() ->
			{
				JLabel valueLabel = valueByName.computeIfAbsent(name, this::addLine);
				valueLabel.setText(value);
				// A value wider than the line is cut short there; hovering shows all of it.
				valueLabel.setToolTipText(value);
				revalidate();
			});
		}

		private <T> void addPicker(String name, T[] choices, Consumer<T> onPick)
		{
			SwingUtilities.invokeLater(() ->
			{
				JComboBox<T> picker = new JComboBox<>(choices);
				picker.addActionListener(event -> onPick.accept(picker.getItemAt(picker.getSelectedIndex())));
				addNamed(name, picker);
			});
		}

		private void addButton(String name, Runnable onPress)
		{
			SwingUtilities.invokeLater(() ->
			{
				JButton button = new JButton(name);
				button.addActionListener(event -> onPress.run());
				add(button);
				revalidate();
			});
		}

		private void addField(String name, Consumer<String> onEnter)
		{
			SwingUtilities.invokeLater(() ->
			{
				JTextField field = new JTextField();
				field.addActionListener(event -> onEnter.accept(field.getText()));
				addNamed(name, field);
			});
		}

		private void addNamed(String name, JComponent control)
		{
			JLabel nameLabel = new JLabel(name);
			nameLabel.setFont(FontManager.getRunescapeSmallFont());
			nameLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			nameLabel.setBorder(new EmptyBorder(0, 0, 0, EDGE));

			JPanel line = new JPanel(new BorderLayout());
			line.setOpaque(false);
			line.add(nameLabel, BorderLayout.WEST);
			line.add(control, BorderLayout.CENTER);
			add(line);
			revalidate();
		}

		private JLabel addLine(String name)
		{
			JLabel nameLabel = new JLabel(name);
			nameLabel.setFont(FontManager.getRunescapeSmallFont());
			nameLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			nameLabel.setBorder(new EmptyBorder(0, 0, 0, EDGE));

			JLabel valueLabel = new JLabel("", SwingConstants.RIGHT);
			valueLabel.setFont(FontManager.getRunescapeFont());
			valueLabel.setForeground(Color.WHITE);

			JPanel line = new JPanel(new BorderLayout());
			line.setOpaque(false);
			line.add(nameLabel, BorderLayout.WEST);
			line.add(valueLabel, BorderLayout.CENTER);
			add(line);
			return valueLabel;
		}
	}
}
