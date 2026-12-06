package com.cluehelper.guide;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.StrictFake;
import com.cluehelper.campaign.CampaignReplay;
import com.cluehelper.memory.BankMemory;
import com.cluehelper.memory.FakeProfileConfig;
import com.cluehelper.memory.MemoryStore;
import com.cluehelper.memory.StashMemory;
import com.cluehelper.player.PlayerModel;
import com.cluehelper.player.Position;
import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.poh.PohService;
import com.cluehelper.route.Plan;
import com.cluehelper.route.PlanStart;
import com.cluehelper.route.Route;
import com.cluehelper.route.RoutePlanner;
import com.cluehelper.route.StepNeeds;
import com.cluehelper.step.Stage;
import com.cluehelper.step.Step;
import com.cluehelper.step.SubStep;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.util.Providers;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import org.junit.Test;
import static org.junit.Assert.assertTrue;

/**
 * Every replayed campaign guide followed by a player who does exactly what each line says, one line at a time, on a
 * fixed plan: each line ends on the tick its action lands, never on a tick where nothing happens, and the walk ends on
 * the step's act. The campaign checks only the listed lines; this runs the guide that follows them.
 */
public class StepGuideWalkTest
{
	private static final Path PROBLEMS = Paths.get("build/guide-walk");
	private static final Path ITEMS = Paths.get("src/test/resources/gear-acts/items.tsv");
	private static final int MOST_LINES = 60;
	private static final int TELEPORT_ANIMATION = 714;
	private static final int ANIMATION_TICKS = 2;
	private static final int GEAR_ROUNDS = 4;
	private static final int CHAIN_HOP_TILES = 64;
	private static final int URI = 1;
	/** Ids for items the player gains by name only (a scroll out of its book), past every real item id. */
	private static final int NAMED_ITEMS = 1_000_000;
	/**
	 * The vars a recording never reads but the guide does, as they stand away from their objects; the bank's Quantity
	 * setting at the game's default (1, no X yet), which recordings made before the guide read it lack.
	 */
	private static final Map<Integer, Integer> UNRECORDED_VARBITS = Map.of(VarbitID.WILDERNESS_PORTAL_CHOICE, 0,
		VarbitID.QUETZAL_LAST_DESTINATION, 0, VarbitID.BANK_QUANTITY_TYPE, 0, VarbitID.BANK_REQUESTEDQUANTITY, 0);
	/** A scene is this many tiles across, with the player in its middle. */
	private static final int SCENE_HALF = 52;

	private final Map<Integer, String[]> items = new HashMap<>();
	private Map<Integer, String> names;

	@Test
	public void eachGuideAdvancesOncePerActionAndEndsOnTheStepsAct() throws IOException
	{
		assertNoProblems("each-guide.txt", walkEach(guide -> true, Walk::play));
	}

	/** A clue's step keys repeat (a Sherlock task, a cryptic text), so a step can come round again in one session. */
	@Test
	public void aStepPlayedAgainIsGuidedAsTheFirstTime() throws IOException
	{
		assertNoProblems("played-again.txt", walkEach(StepGuideWalkTest::hasTask, walk ->
		{
			List<String> first = walk.play();
			List<String> firstReplanned = walk.replanned;
			walk.beginTheTask();
			walk.stepGuide.stop();
			walk.world.reset();
			List<String> again = walk.play();
			boolean same = again.equals(first) && walk.replanned.equals(firstReplanned);
			return same ? List.of() : List.of("played again: " + again + " then " + walk.replanned + ", the first time: " + first + " then " + firstReplanned);
		}));
	}

	/** Every guide with a route that {@code walked} keeps, played by {@code play}: a count, then each problem with its step's key. */
	private List<String> walkEach(Predicate<CampaignReplay.Guide> walked, Function<Walk, List<String>> play) throws IOException
	{
		Files.readAllLines(ITEMS).forEach(line -> items.put(Integer.parseInt(line.split("\t")[0]), line.split("\t", -1)));
		names = CampaignReplay.itemNames();
		List<String> problems = new ArrayList<>();
		int[] count = {0};
		CampaignReplay.eachGuide(guide ->
		{
			if (guide.getPlan().getBest() != null && walked.test(guide))
			{
				count[0]++;
				play.apply(new Walk(guide)).forEach(problem -> problems.add(guide.getKey() + ": " + problem));
			}
		});
		assertTrue("no guide walked", count[0] > 0);
		problems.add(0, problems.size() + " problems over " + count[0] + " guides");
		return problems;
	}

	private static void assertNoProblems(String file, List<String> problems) throws IOException
	{
		Path written = PROBLEMS.resolve(file);
		Files.createDirectories(PROBLEMS);
		Files.write(written, problems, StandardCharsets.UTF_8);
		assertTrue(problems.stream().limit(MOST_LINES).collect(Collectors.joining("\n")) + "\nall in " + written, problems.size() == 1);
	}

	private static boolean hasTask(CampaignReplay.Guide guide)
	{
		return guide.getStep().getStages().stream().anyMatch(stage -> stage.getKind() == Stage.Kind.TASK);
	}

	/** One guide played by a perfect player, from the recording's tile and loadout. */
	private final class Walk
	{
		final CampaignReplay.Guide guide;
		final World world;
		final FixedRoutes routes;
		final StepGuide stepGuide;
		final StashMemory stash;
		final DepositReminder deposit;
		final BankMemory bank;
		List<String> problems;
		int notified;
		/** The line the walk ended on: the step's act, unless something went wrong. */
		SubStep reached;
		/** What is left to do once the planner plans again at the act, as it does each tick. */
		List<String> replanned;

		Walk(CampaignReplay.Guide guide)
		{
			this.guide = guide;
			world = new World(guide);
			routes = new FixedRoutes(guide);
			Injector injector = Guice.createInjector(binder ->
			{
				binder.bind(Client.class).toInstance(world.client);
				binder.bind(RoutePlanner.class).toProvider(Providers.of(routes));
				binder.bind(PlayerModel.class).toProvider(Providers.of(world.player));
				binder.bind(StepNeeds.class).toProvider(Providers.of(guide.getNeeds()));
				binder.bind(SubSteps.class).toProvider(Providers.of(guide.getLister()));
				binder.bind(MemoryStore.class).toProvider(Providers.of(world.store));
				binder.bind(PohService.class).toProvider(Providers.of(new PohService()));
				binder.bind(EasyTeleportsNames.class).toProvider(Providers.of(noRenames()));
				binder.bind(ClueHelperConfig.class).toInstance(StrictFake.of(ClueHelperConfig.class, Map.of()));
			});
			stepGuide = injector.getInstance(StepGuide.class);
			stash = injector.getInstance(StashMemory.class);
			deposit = injector.getInstance(DepositReminder.class);
			bank = injector.getInstance(BankMemory.class);
		}

		List<String> play()
		{
			problems = new ArrayList<>();
			try
			{
				stepGuide.start();
				stepGuide.addListener(() -> notified++);
				routes.listener.accept(guide.getPlan());
				for (int line = 0; line <= stepGuide.getSteps().size(); line++)
				{
					SubStep listed = listedNow();
					if (listed == null || isStepsAct(listed) || !doWithoutIdleAdvance(listed))
					{
						break;
					}
				}
				SubStep last = listedNow();
				reached = last;
				boolean endsTheList = index() == stepGuide.getSteps().size() - 1;
				if (last == null || !isStepsAct(last) || !endsTheList && last.getStage() == null)
				{
					problems.add("ended on #" + index() + " " + describe(last) + " of " + stepGuide.getSteps().size());
				}
				routes.listener.accept(guide.getPlan());
				replanned = shape(stepGuide.getSteps().subList(index(), stepGuide.getSteps().size()));
				boolean stillToBank = guide.getPlan().getBest().isBanked();
				if (!stillToBank && !describe(listedNow()).equals(describe(last)))
				{
					problems.add("a new plan at " + describe(last) + " shows " + describe(listedNow()));
				}
				if (!routes.refused.isEmpty())
				{
					problems.add("refused " + routes.refused);
				}
			}
			catch (RuntimeException e)
			{
				problems.add("threw at #" + index() + " " + describe(listedNow()) + ": " + e + " at " + pluginFrame(e));
			}
			return problems;
		}

		/** The player starts the task the walk ended on, on its object. */
		void beginTheTask()
		{
			if (reached != null && reached.isTask() && !reached.getStage().getObjectIds().isEmpty())
			{
				MenuTarget object = MenuTarget.builder().objectIds(reached.getStage().getObjectIds()).build();
				stepGuide.onMenuOptionClicked(new MenuOptionClicked(world.click(object)));
			}
		}

		/**
		 * An idle tick first, which must not move the guide, then the line's action, which must end exactly that line. Lines
		 * already done where the action leaves the player (a walk to where the teleport lands) are passed over with it.
		 */
		private boolean doWithoutIdleAdvance(SubStep listed)
		{
			int at = index();
			int heard = notified;
			world.tick(stepGuide);
			if (index() != at)
			{
				problems.add("an idle tick advanced past #" + at + " " + describe(listed));
				return false;
			}
			if (notified != heard)
			{
				problems.add("an idle tick refreshed the box at #" + at + " " + describe(listed));
			}
			List<String> shape = shape(stepGuide.getSteps());
			if (!act(listed))
			{
				problems.add("can't play #" + at + " " + describe(listed));
				return false;
			}
			if (!shape(stepGuide.getSteps()).equals(shape))
			{
				problems.add("relisted after #" + at + " " + describe(listed) + " as " + kinds(stepGuide.getSteps()) + " at #" + index());
				return false;
			}
			List<SubStep> passed = stepGuide.getSteps().subList(Math.min(at + 1, index()), Math.max(at + 1, index()));
			if (index() <= at || !passed.stream().allMatch(this::isDoneHere))
			{
				problems.add("#" + at + " " + describe(listed) + " moved the guide to #" + index() + " of " + kinds(stepGuide.getSteps()));
				return false;
			}
			return true;
		}

		/** A walk whose goal the player stands at, or gear already on: nothing to do, so not shown. */
		private boolean isDoneHere(SubStep sub)
		{
			boolean walk = sub.getKind() == SubStep.Kind.WALK || sub.getKind() == SubStep.Kind.WALK_TO_CLUE;
			return walk && sub.getGoal() != null && world.tile.distanceTo2D(sub.getGoal()) <= sub.getRadius()
				|| sub.getKind() == SubStep.Kind.ACT && sub.isPreparation();
		}

		/** Does what the line says; false when there is nothing the player could do. */
		private boolean act(SubStep listed)
		{
			switch (listed.getKind())
			{
				case WALK:
				case WALK_TO_CLUE:
				case WILDERNESS_EXIT:
				case EXIT:
					return listed.getGoal() != null && world.tickAt(stepGuide, listed.getGoal());
				case ENTER:
					return world.tickAt(stepGuide, listed.getWayIn().getTo());
				case TELEPORT:
				case FAIRY_RING:
					return teleport(listed);
				case SPELLBOOK_SWAP:
				case CHANGE_BOOK:
					world.book = listed.getBook().ordinal();
					return world.tick(stepGuide);
				case BANK:
					WidgetLoaded opened = new WidgetLoaded();
					opened.setGroupId(InterfaceID.BANKMAIN);
					bank.onWidgetLoaded(opened);
					stepGuide.onWidgetLoaded(opened);
					return true;
				case WITHDRAW:
					listed.getBankItems().forEach(id -> world.inventory.merge(id, 1, Math::max));
					listed.getCarriedAfterBank().forEach((id, count) -> world.inventory.merge(id, count, Math::max));
					bank.onWidgetClosed(new WidgetClosed(InterfaceID.BANKMAIN, 0, true));
					return world.tick(stepGuide);
				default:
					return doAct(listed);
			}
		}

		private boolean teleport(SubStep listed)
		{
			stepGuide.onMenuOptionClicked(new MenuOptionClicked(world.click(stepGuide.getHighlights().getMenuTarget())));
			world.animation = listed.getKind() == SubStep.Kind.FAIRY_RING ? net.runelite.api.gameval.AnimationID.HUMAN_FAIRY_VANISH
				: TELEPORT_ANIMATION;
			for (int tick = 0; tick < ANIMATION_TICKS; tick++)
			{
				world.tick(stepGuide);
				if (!routes.held.getAsBoolean())
				{
					problems.add("a plan is not held during " + describe(listed));
				}
			}
			world.animation = -1;
			WorldPoint landing = listed.getGoal() != null ? listed.getGoal() : world.tile.dx(CHAIN_HOP_TILES);
			return world.tickAt(stepGuide, landing);
		}

		private boolean doAct(SubStep act)
		{
			switch (act.getDone())
			{
				case WORN:
				case SLOTS_EMPTY:
					int at = index();
					for (int round = 0; round < GEAR_ROUNDS && index() == at; round++)
					{
						Set<Integer> outlined = stepGuide.getHighlights().getItems();
						if (outlined.isEmpty() && act.getDone() == SubStep.Done.WORN)
						{
							outlined = wornWithoutOutline(act);
						}
						if (outlined.isEmpty())
						{
							return false;
						}
						world.dress(outlined, act.getDone() == SubStep.Done.WORN);
						world.tick(stepGuide);
					}
					return true;
				case STASH_WITHDRAWN:
					guide.getStep().getRequirements().getItems().forEach(need -> GearActsGoldenTest.ids(need).forEach(id -> world.inventory.put(id, 1)));
					guide.getEmptiedStashes().add(guide.getStep().getRequirements().getStashObjectId());
					return world.tick(stepGuide);
				case STASH_DEPOSITED:
					MenuEntry search = StrictFake.of(MenuEntry.class, Map.of("getOption", a -> "Search", "getIdentifier", a -> deposit.getStashId()));
					stash.onMenuOptionClicked(new MenuOptionClicked(search));
					return chat("You deposit your items into the STASH unit.");
				case URI_HERE:
					world.uriBeside = true;
					return world.tick(stepGuide);
				case CHALLENGE_ITEM:
					world.gain("Challenge scroll (hard)");
					return world.tick(stepGuide);
				case ITEM_CARRIED:
					world.gain(act.getCarriedWhenDone());
					return world.tick(stepGuide);
				case ITEM_GONE:
					world.loseNamed(act.getActItemNamed());
					return world.tick(stepGuide);
				case ITEMS_GONE:
					act.getActItems().forEach(id -> world.inventory.remove(id));
					act.getActItems().forEach(id -> world.worn.remove(id));
					return world.tick(stepGuide);
				case ITEM_HELD:
					world.inventory.put(act.getHeldWhenDone().iterator().next(), 1);
					return world.tick(stepGuide);
				case TRACK_PLAYING:
					world.playing = act.getTrack();
					return world.tick(stepGuide);
				default:
					return false;
			}
		}

		/** Gear the guide can't outline, as an NPC puts it on (Larry's suit): one of each piece the act and the way in want. */
		private Set<Integer> wornWithoutOutline(SubStep act)
		{
			Set<Integer> pieces = new HashSet<>();
			act.getWorn().forEach(need -> GearActsGoldenTest.ids(need).stream().findFirst().ifPresent(pieces::add));
			if (act.isWornWayIn())
			{
				guide.getStep().getData().wornRequiresFor(quest -> true, Set.of()).forEach(need -> need.getIds().stream().findFirst().ifPresent(pieces::add));
			}
			return pieces;
		}

		private boolean chat(String line)
		{
			ChatMessage message = new ChatMessage(null, ChatMessageType.GAMEMESSAGE, "", line, "", 0);
			stash.onChatMessage(message);
			stepGuide.onChatMessage(message);
			return world.tick(stepGuide);
		}

		private SubStep listedNow()
		{
			int at = index();
			return at < stepGuide.getSteps().size() ? stepGuide.getSteps().get(at) : null;
		}

		private int index()
		{
			return (Integer) read(stepGuide, "index");
		}

		private boolean isStepsAct(SubStep sub)
		{
			return sub.getKind() == SubStep.Kind.ACT && sub.getDone() == SubStep.Done.STEP_CHANGES;
		}
	}

	/** The planner's side as the guide sees it: one plan, committed to its best route, from the recording's start. */
	private static final class FixedRoutes extends RoutePlanner
	{
		final CampaignReplay.Guide guide;
		final List<String> refused = new ArrayList<>();
		Consumer<Plan> listener;
		BooleanSupplier held = () -> false;

		FixedRoutes(CampaignReplay.Guide guide)
		{
			this.guide = guide;
		}

		@Override
		public Runnable addListener(Consumer<Plan> listener)
		{
			this.listener = listener;
			return () -> this.listener = null;
		}

		@Override
		public void holdWhile(BooleanSupplier travelling)
		{
			held = travelling;
		}

		@Override
		public PlanStart getStart()
		{
			return guide.getInput().getStart();
		}

		@Override
		public Step travelStep()
		{
			return guide.getStep();
		}

		@Override
		public Plan getPlan()
		{
			return guide.getPlan();
		}

		@Override
		public Route getCommitted()
		{
			return guide.getPlan().getBest();
		}

		@Override
		public void onCapeChangesRefused()
		{
			refused.add("cape changes");
		}

		@Override
		public void onRowRefused(String row)
		{
			refused.add(row);
		}
	}

	/** What the game shows the guide: the player's tile, animation, items, book, the bank and the music tab. */
	private final class World
	{
		final CampaignReplay.Guide guide;
		final PlayerModel player = new PlayerModel();
		final MemoryStore store;
		final Map<Integer, Integer> inventory = new TreeMap<>();
		final Map<Integer, Integer> worn = new TreeMap<>();
		final Map<Integer, String> gainedNames = new HashMap<>();
		final Client client;
		final Map<Integer, Integer> varbits = new HashMap<>(UNRECORDED_VARBITS);
		WorldPoint tile;
		int tick;
		int animation = -1;
		int book;
		boolean uriBeside;
		String playing = "";

		World(CampaignReplay.Guide guide)
		{
			this.guide = guide;
			FakeProfileConfig profiles = new FakeProfileConfig();
			profiles.logIn("walk");
			store = profiles.newStore();
			varbits.putAll(guide.getPlayer().getVarbits());
			client = client();
			set(player, "client", client);
			reset();
		}

		/** Back where the recording stood, carrying what it carried. */
		void reset()
		{
			PlayerSnapshot recorded = guide.getPlayer();
			inventory.clear();
			inventory.putAll(recorded.getInventory());
			worn.clear();
			worn.putAll(recorded.getWorn());
			tile = guide.getInput().getStart().getTile();
			book = recorded.getSpellbook() == null ? 0 : recorded.getSpellbook().getBook().ordinal();
			animation = -1;
			uriBeside = false;
			playing = "";
			sync();
		}

		/** One game tick: the player model reads the world, then the guide runs. */
		boolean tick(StepGuide stepGuide)
		{
			tick++;
			sync();
			stepGuide.onGameTick();
			return true;
		}

		boolean tickAt(StepGuide stepGuide, WorldPoint to)
		{
			tile = to;
			return tick(stepGuide);
		}

		void gain(String name)
		{
			int id = NAMED_ITEMS + gainedNames.size();
			gainedNames.put(id, name);
			inventory.put(id, 1);
		}

		void loseNamed(String nameStart)
		{
			inventory.keySet().removeIf(id -> name(id).toLowerCase().startsWith(nameStart.toLowerCase()));
			worn.keySet().removeIf(id -> name(id).toLowerCase().startsWith(nameStart.toLowerCase()));
		}

		/** Puts the outlined pieces on, or takes them off, whether carried before or not. */
		void dress(Set<Integer> pieces, boolean on)
		{
			for (int id : pieces)
			{
				(on ? inventory : worn).remove(id);
				(on ? worn : inventory).put(id, 1);
			}
		}

		MenuEntry click(MenuTarget target)
		{
			boolean onObject = !target.getObjectIds().isEmpty();
			int item = target.getItemIds().stream().findFirst().orElse(-1);
			Map<String, Function<Object[], Object>> answers = new HashMap<>();
			answers.put("getType", a -> onObject ? MenuAction.GAME_OBJECT_FIRST_OPTION : MenuAction.CC_OP);
			answers.put("getIdentifier", a -> onObject ? target.getObjectIds().iterator().next() : 1);
			answers.put("getOption", a -> target.destination() == null ? "Teleport" : target.destination());
			answers.put("getTarget", a -> item < 0 ? "" : name(item));
			answers.put("getItemId", a -> item);
			answers.put("getParam0", a -> 0);
			answers.put("getParam1", a -> 0);
			answers.put("getWidget", a -> null);
			return StrictFake.of(MenuEntry.class, answers);
		}

		private void sync()
		{
			Position position = new Position(tile, Position.Kind.WORLD);
			set(player, "position", position);
			set(player, "snapshot", guide.getPlayer().toBuilder().position(position).inventory(new HashMap<>(inventory))
				.worn(new HashMap<>(worn)).build());
		}

		/** By the recordings' names, then the gear table's; a carried item neither knows is read only to match a name's start. */
		private String name(int id)
		{
			String name = gainedNames.containsKey(id) ? gainedNames.get(id) : names.get(id);
			if (name == null && items.containsKey(id))
			{
				name = items.get(id)[1];
			}
			return name == null ? "item " + id : name;
		}

		private String[] actions(int id)
		{
			String joined = items.containsKey(id) ? items.get(id)[3] : "";
			return Arrays.stream(joined.split("\\|", -1)).map(action -> action.isEmpty() ? null : action).toArray(String[]::new);
		}

		private Item[] wornBySlot()
		{
			List<Item> slots = new ArrayList<>(Collections.nCopies(EquipmentInventorySlot.values().length, new Item(-1, 0)));
			worn.forEach((id, count) ->
			{
				int slot = items.containsKey(id) ? Integer.parseInt(items.get(id)[2]) : -1;
				if (slot >= 0)
				{
					slots.set(slot, new Item(id, count));
				}
				else
				{
					slots.add(new Item(id, count));
				}
			});
			return slots.toArray(new Item[0]);
		}

		private Client client()
		{
			Map<String, Function<Object[], Object>> answers = new HashMap<>();
			answers.put("getTickCount", a -> tick);
			answers.put("getLocalPlayer", a -> StrictFake.of(Player.class, Map.of(
				"getAnimation", b -> animation,
				"getWorldLocation", b -> tile,
				"getInteracting", b -> null)));
			answers.put("getTopLevelWorldView", a -> worldView());
			answers.put("getVarbitValue", a -> (Integer) a[0] == VarbitID.SPELLBOOK ? book : recorded(varbits, "varbit", a[0]));
			answers.put("getVarpValue", a -> recorded(guide.getPlayer().getVarps(), "varp", a[0]));
			answers.put("getItemDefinition", a -> StrictFake.of(ItemComposition.class, Map.of(
				"getName", b -> name((Integer) a[0]),
				"getId", b -> a[0],
				"getNote", b -> -1,
				"getInventoryActions", b -> actions((Integer) a[0]))));
			answers.put("getNpcDefinition", a -> StrictFake.of(NPCComposition.class, Map.of(
				"getName", b -> "npc " + a[0],
				"getId", b -> a[0],
				"getActions", b -> new String[0],
				"getConfigs", b -> null)));
			answers.put("getItemContainer", a -> container((Integer) a[0]));
			answers.put("getWidget", a -> a.length == 1 && (Integer) a[0] == InterfaceID.Music.NOW_PLAYING_TEXT
				? StrictFake.of(Widget.class, Map.of("getText", b -> playing)) : null);
			answers.put("getObjectDefinition", a -> StrictFake.of(ObjectComposition.class, Map.of(
				"getImpostorIds", b -> null,
				"getVarbitId", b -> -1,
				"getId", b -> a[0],
				"getName", b -> "object " + a[0],
				"getActions", b -> new String[0])));
			answers.put("isWidgetSelected", a -> false);
			return StrictFake.of(Client.class, answers);
		}

		private ItemContainer container(int id)
		{
			Item[] contents = id == InventoryID.WORN ? wornBySlot()
				: inventory.entrySet().stream().map(item -> new Item(item.getKey(), item.getValue())).toArray(Item[]::new);
			if (id != InventoryID.WORN && id != InventoryID.INV)
			{
				return null;
			}
			return StrictFake.of(ItemContainer.class, Map.of("getItems", b -> contents));
		}

		private WorldView worldView()
		{
			List<NPC> npcs = uriBeside ? List.of(StrictFake.of(NPC.class, Map.of(
				"getName", b -> "Uri",
				"getId", b -> URI,
				"isDead", b -> false,
				"getTransformedComposition", b -> null,
				"getWorldLocation", b -> tile))) : List.of();
			IndexedObjectSet<NPC> set = new IndexedObjectSet<>()
			{
				@Override
				public NPC byIndex(int index)
				{
					return null;
				}

				@Override
				public Iterator<NPC> iterator()
				{
					return npcs.iterator();
				}
			};
			Scene scene = StrictFake.of(Scene.class, Map.of("getTiles", b -> new Tile[Constants.MAX_Z][2 * SCENE_HALF][2 * SCENE_HALF]));
			return StrictFake.of(WorldView.class, Map.of(
				"npcs", b -> set,
				"getScene", b -> scene,
				"getPlane", b -> tile.getPlane(),
				"getId", b -> -1,
				"getSizeX", b -> 2 * SCENE_HALF,
				"getSizeY", b -> 2 * SCENE_HALF,
				"getBaseX", b -> tile.getX() - SCENE_HALF,
				"getBaseY", b -> tile.getY() - SCENE_HALF,
				"contains", b -> isInScene((WorldPoint) b[0])));
		}

		private boolean isInScene(WorldPoint point)
		{
			return Math.abs(point.getX() - tile.getX()) < SCENE_HALF && Math.abs(point.getY() - tile.getY()) < SCENE_HALF;
		}

		private int recorded(Map<Integer, Integer> values, String kind, Object id)
		{
			Integer value = values.get((Integer) id);
			if (value == null)
			{
				throw new IllegalStateException("no recorded " + kind + " " + id);
			}
			return value;
		}
	}

	private static String describe(SubStep sub)
	{
		return sub == null ? "nothing" : sub.getKind() + (sub.getKind() == SubStep.Kind.ACT ? "/" + sub.getDone() : "") + " '" + sub.getText() + "'";
	}

	/** Where the plugin's own code was when it threw, past the fakes' frames. */
	private static String pluginFrame(Throwable thrown)
	{
		return Arrays.stream(thrown.getStackTrace())
			.filter(frame -> frame.getClassName().startsWith("com.cluehelper.") && !frame.getClassName().startsWith(StrictFake.class.getName())
				&& !frame.getClassName().startsWith(StepGuideWalkTest.class.getName()))
			.findFirst().map(StackTraceElement::toString).orElse("?");
	}

	/** What a list asks of the player, without the wording that refreshes as it goes (the items still to put on). */
	private static List<String> shape(List<SubStep> listed)
	{
		return listed.stream().map(sub -> sub.getKind() + " " + sub.getDone() + " " + sub.getGoal()).collect(Collectors.toList());
	}

	private static String kinds(List<SubStep> listed)
	{
		return listed.stream().map(StepGuideWalkTest::describe).collect(Collectors.joining(", ", "[", "]"));
	}

	private static EasyTeleportsNames noRenames()
	{
		EasyTeleportsNames names = new EasyTeleportsNames();
		set(names, "renames", List.of());
		return names;
	}

	private static Object read(Object owner, String name)
	{
		try
		{
			return field(owner, name).get(owner);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("can't read " + name, e);
		}
	}

	private static void set(Object owner, String name, Object value)
	{
		try
		{
			field(owner, name).set(owner, value);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("can't set " + name, e);
		}
	}

	private static Field field(Object owner, String name) throws NoSuchFieldException
	{
		Field field = owner.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}
}
