package com.cluehelper;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Fact;
import com.cluehelper.model.Tier;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.player.Remembered.Storage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import net.runelite.api.Client;
import net.runelite.api.NPCComposition;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.plugins.cluescrolls.ClueScrollPlugin;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;
import net.runelite.http.api.RuneLiteAPI;

/**
 * The frozen build of v1 that v2 is compared with. Its classes have the names of v2's own packages, so they are
 * loaded apart from v2's and asked by their names.
 */
public final class TheJudge
{
	/** In the recordings repository, which lies beside the plugin's folder on a PC that develops the plugin. */
	public static final Path JAR = Path.of("..", "Clue-Helper-Recordings", "judge", "clue-helper-v1-29c3a36.jar");
	private static final String PLAYER = "com.cluehelper.player.";
	private static final String TRANSPORT = "com.cluehelper.transport.";
	private static final String ROUTE = "com.cluehelper.route.";
	private static final String STEP = "com.cluehelper.step.";
	private static final String NO_NODE = "NO_NODE";
	private static final int ONE = 1;
	private static final long NOW = 0;
	private static final int CAPE_CHANGES_A_DAY = 5;
	// v2's default for the walk from where the player lands inside the house to a piece, in the tools' table of times.
	private static final int WALK_INSIDE_THE_HOUSE = 5;
	private static final String NEXUS_SLOT = "POH_NEXUS_TELE_";
	/** The judge asks for Grand Exchange, Seers' Village and Yanille by numbers no slot holds: they come with the first place. */
	private static final Map<Integer, Integer> SECOND_LINE_IN_THE_NEXUS = Map.of(1, 151, 4, 154, 6, 156);
	private static final String QUEST_CAPE_EARNED = "quest cape earned";
	private static final String MUSIC_CAPE_EARNED = "music cape earned";
	private static final String STASH_UNIT = "stash unit ";
	private static final String A_BONUS = "+";
	/** What the plugin remembers of an account, by the judge's own word for it. */
	private static final Map<String, String> UNLOCKS = Map.of("xerics honour", "XERICS_HONOUR", "canoe axe", "CANOE_AXE");
	private static final Map<String, String> PLANTED_TREES = Map.of(
		"spirit tree grown at brimhaven", "Brimhaven",
		"spirit tree grown at etceteria", "Etceteria",
		"spirit tree grown at farming guild", "Farming Guild",
		"spirit tree grown at hosidius", "Hosidius",
		"spirit tree grown at port sarim", "Port Sarim");
	private static final List<Fact> FACTS = new BakedFile(RuneLiteAPI.GSON).load("facts", Fact.class);

	private final ClassLoader classes;
	private final Object engine;
	private final List<?> teleports;
	private final Object catalog;
	private RoutePlanner routePlanner;

	private TheJudge(ClassLoader classes)
	{
		this.classes = classes;
		IntFunction<String> itemNames = id -> "item " + id;
		this.engine = make(TRANSPORT + "AvailabilityEngine",
			callStatic(PLAYER + "RuneModel", "read", RuneLiteAPI.GSON), itemNames);
		this.catalog = callStatic(TRANSPORT + "Catalog", "read", RuneLiteAPI.GSON);
		this.teleports = (List<?>) call(catalog, "getTeleports");
	}

	/** The judge, or nothing on a PC that does not have the recordings repository. */
	public static Optional<TheJudge> onThisPc()
	{
		if (!Files.exists(JAR))
		{
			return Optional.empty();
		}
		try
		{
			return Optional.of(new TheJudge(new OwnClassesFirst(JAR.toUri().toURL())));
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The judge at " + JAR + " cannot be opened", e);
		}
	}

	public boolean hasLevel(MadeUpAccount account, Skill skill, int level)
	{
		Object need = callStatic(TRANSPORT + "LevelNeed", "ofSkill", skill, level);
		return isAvailable(judged(account, call(requirements(), "levels", List.of(need))));
	}

	public boolean hasFinished(MadeUpAccount account, Quest quest)
	{
		return isAvailable(judged(account, call(requirements(), "quests", Set.of(quest))));
	}

	/** Whether the account has the item anywhere the judge looks: carried, worn, banked or in the group storage. */
	public boolean owns(MadeUpAccount account, int item)
	{
		return isAvailable(judged(account, oneOf(item)));
	}

	/** Whether the account has the item with it: not in the bank or the group storage. */
	public boolean hasWithIt(MadeUpAccount account, int item)
	{
		return isAvailableWithWhatIsWithIt(judged(account, oneOf(item)));
	}

	/** The tier the judge's own step for the clue has. */
	public Tier tierOf(ClueScroll clue)
	{
		Object step = call(stepResolver(), "resolve", clue, clueScrollPluginOf(MadeUpAccount.all().get(0)));
		return Tier.valueOf(call(step, "getTier").toString().toUpperCase());
	}

	private Object stepResolver()
	{
		Object stepIndex = callStatic(STEP + "StepIndex", "read", RuneLiteAPI.GSON);
		Supplier<Object> theIndex = () -> stepIndex;
		return make(STEP + "StepResolver", theIndex);
	}

	/**
	 * The teleports of the judge's own catalog that the account may use from anywhere with what it carries, wears
	 * or has in its rune pouch.
	 */
	public List<Teleport> usableTeleports(MadeUpAccount account)
	{
		Object player = playerOf(account);
		return teleportsFromAnywhere()
			.filter(row -> isAvailableWithWhatIsWithIt(call(engine, "judge", row, player, NOW)))
			.map(TheJudge::teleportOf)
			.collect(Collectors.toList());
	}

	public List<Teleport> everyTeleport()
	{
		return teleportsFromAnywhere().map(TheJudge::teleportOf).collect(Collectors.toList());
	}

	/**
	 * The judge's route for the account from a start to a clue's step, with what it carries and wears only: no bank
	 * stop, no change of book, nothing weighed for what a move uses up.
	 */
	public Answer route(MadeUpAccount account, ClueScroll clue, WorldPoint start)
	{
		return routePlanner().route(account, clue, start);
	}

	/**
	 * The judge's route where it may also stop at a bank and take what the account has banked or in its group
	 * storage: the quicker of that and the route with what is carried and worn.
	 */
	public Answer routeWithTheBank(MadeUpAccount account, ClueScroll clue, WorldPoint start)
	{
		return routePlanner().routeWithTheBank(account, clue, start);
	}

	/**
	 * The tile the judge can start a walk from that lies nearest to a tile on its plane: the tile itself where its
	 * table of walks has it.
	 */
	public WorldPoint nearestStart(WorldPoint tile)
	{
		return routePlanner().nearestStart(tile);
	}

	/** Loads what a route is searched in, which takes a moment. Else the first question does. */
	public void getReadyForRoutes()
	{
		routePlanner();
	}

	private RoutePlanner routePlanner()
	{
		if (routePlanner == null)
		{
			routePlanner = new RoutePlanner();
		}
		return routePlanner;
	}

	/**
	 * Asks how the judge would go from where the player stands to the clue in hand, with all the player has. For the
	 * client thread, on which everything the answer needs is read.
	 *
	 * @param isToDepositFirst whether something is to be put in a bank before the Wilderness or Entrana
	 */
	public Question questionOf(PlayerState player, ClueScrollPlugin clueScrollPlugin, Client client, ClueHelperConfig config, boolean isToDepositFirst)
	{
		return routePlanner().questionOf(player, clueScrollPlugin, client, config, isToDepositFirst);
	}

	/**
	 * What the judge puts in the bank so that a death leaves a loss under the limit, of an inventory of items a death ranks
	 * and prices as given, none of them worn or asked by the step.
	 */
	public Set<Integer> banked(Map<Integer, Integer> held, Map<Integer, Long> keptBy, Map<Integer, Long> loss, Set<Integer> neverKept, int kept, long limit)
	{
		Object atRisk = make(ROUTE + "WildernessRisk$AtRisk", held, keptBy, loss, neverKept, Set.of(), Set.of(), kept, limit);
		IntPredicate isNeeded = item -> false;
		return ((Collection<?>) call(atRisk, "toBank", isNeeded)).stream().map(Integer.class::cast).collect(Collectors.toSet());
	}

	private Stream<?> teleportsFromAnywhere()
	{
		return teleports.stream()
			.filter(row -> !(boolean) call(row, "isLocated"))
			.filter(row -> call(row, "getDestination") != null);
	}

	private static Teleport teleportOf(Object row)
	{
		return new Teleport((String) call(row, "getName"), (WorldPoint) call(row, "getDestination"));
	}

	private static boolean isAvailableWithWhatIsWithIt(Object availability)
	{
		List<?> itemsTheJudgeWouldUse = (List<?>) call(availability, "getWitness");
		return isAvailable(availability) && itemsTheJudgeWouldUse.stream()
			.noneMatch(use -> (boolean) call(call(use, "getContainer"), "isStored"));
	}

	private Object oneOf(int item)
	{
		Object branch = make(TRANSPORT + "ItemClause$Branch", List.of(item), ONE, null, null, null);
		Object clause = make(TRANSPORT + "ItemClause", List.of(branch), false, null);
		return call(requirements(), "items", List.of(clause));
	}

	private Object requirements()
	{
		return callStatic(TRANSPORT + "Requirements", "builder");
	}

	/** Has the judge say whether the account may use a transport that asks only this, and with which items. */
	private Object judged(MadeUpAccount account, Object requirements)
	{
		Object row = callStatic(TRANSPORT + "CatalogRow", "builder");
		call(row, "name", "asked by a test");
		call(row, "category", constant(TRANSPORT + "Category", "ITEM"));
		call(row, "requirements", call(requirements, "build"));
		return call(engine, "judge", call(row, "build"), playerOf(account), NOW);
	}

	private static boolean isAvailable(Object availability)
	{
		return (boolean) call(availability, "isAvailable");
	}

	/** The account as the judge reads a player. */
	private Object playerOf(MadeUpAccount account)
	{
		return call(playerAt(account, account.getTile()), "build");
	}

	/** The account standing on a tile, as a builder of the judge's player. */
	private Object playerAt(MadeUpAccount account, WorldPoint tile)
	{
		return playerOf(account.playerStateAt(tile), account.getVarbits(), account.getVarps());
	}

	/** A player as a builder of the judge's own. Its vars are given apart, as the judge tells a var that was not read from one that is 0. */
	private Object playerOf(PlayerState player, Map<Integer, Integer> varbits, Map<Integer, Integer> varps)
	{
		Map<Quest, QuestState> quests = new EnumMap<>(Quest.class);
		for (Quest quest : Quest.values())
		{
			quests.put(quest, player.getFinishedQuests().contains(quest.getId()) ? QuestState.FINISHED
				: player.getStartedQuests().contains(quest.getId()) ? QuestState.IN_PROGRESS : QuestState.NOT_STARTED);
		}
		boolean isPouchCarried = !Collections.disjoint(player.getCarried().keySet(), PlayerState.RUNE_POUCHES);
		Object judged = callStatic(PLAYER + "PlayerSnapshot", "builder");
		call(judged, "position", make(PLAYER + "Position", player.getTile(), constant(PLAYER + "Position$Kind", "WORLD")));
		call(judged, "membersWorld", player.isMembersWorld());
		call(judged, "accountType", callStatic(PLAYER + "AccountType", "of", player.varbit(VarbitID.IRONMAN)));
		call(judged, "inventory", isPouchCarried ? withoutThePouchsRunes(player) : player.getCarried());
		call(judged, "worn", player.getWorn());
		call(judged, "pouch", isPouchCarried ? player.getPouchRunes() : Map.of());
		call(judged, "bank", storedIn(player, Storage.BANK));
		call(judged, "groupStorage", storedIn(player, Storage.GROUP_STORAGE));
		call(judged, "realLevels", levelsOf(player::level));
		call(judged, "boostedLevels", levelsOf(player::boostedLevel));
		call(judged, "totalLevel", player.getTotalLevel());
		call(judged, "combatLevel", player.getCombatLevel());
		call(judged, "spellbook", spellbookOf(player));
		call(judged, "questsRead", true);
		call(judged, "quests", quests);
		call(judged, "varbits", varbits);
		call(judged, "varps", varps);
		call(judged, "freeInventorySlots", player.getFreeInventorySlots());
		call(judged, "house", houseOf(player));
		call(judged, "charges", chargesOf(player));
		call(judged, "unlocks", knownOf(player, UNLOCKS));
		call(judged, "plantedTrees", knownOf(player, PLANTED_TREES));
		return judged;
	}

	private static Map<Integer, Integer> withoutThePouchsRunes(PlayerState player)
	{
		Map<Integer, Integer> inTheInventory = new HashMap<>(player.getCarried());
		player.getPouchRunes().forEach((rune, amount) -> inTheInventory.computeIfPresent(rune, (id, carried) -> carried > amount ? carried - amount : null));
		return inTheInventory;
	}

	private static Map<Integer, Integer> storedIn(PlayerState player, Storage storage)
	{
		return Optional.ofNullable(player.getStored().get(storage)).map(Remembered.Seen::getItems).orElse(Map.of());
	}

	private static Map<Skill, Integer> levelsOf(Function<Skill, Integer> levelOf)
	{
		return Stream.of(Skill.values()).collect(Collectors.toMap(Function.identity(), levelOf));
	}

	private static Optional<Integer> remembered(PlayerState player, String fact)
	{
		return Optional.ofNullable(player.getRemembered().get(fact)).map(Remembered.Value::getValue);
	}

	private static boolean isKnown(PlayerState player, String fact)
	{
		return remembered(player, fact).orElse(0) > 0;
	}

	private static Set<String> knownOf(PlayerState player, Map<String, String> judgesWordByFact)
	{
		return judgesWordByFact.entrySet().stream().filter(word -> isKnown(player, word.getKey())).map(Map.Entry::getValue).collect(Collectors.toSet());
	}

	private Map<Integer, Object> chargesOf(PlayerState player)
	{
		Map<Integer, Object> chargeByItem = new HashMap<>();
		FACTS.stream().filter(fact -> fact.getKind() == Fact.Kind.CHARGE).forEach(fact -> remembered(player, fact.getName())
			.ifPresent(uses -> fact.getItems().forEach(item -> chargeByItem.put(item, make(PLAYER + "Charge", uses)))));
		return chargeByItem;
	}

	/**
	 * The player's house as the judge reads it from a look around: the objects of every piece the player has learned,
	 * the destinations its nexus's slots hold, and v2's walk to each piece: the player's own, else the default. An object
	 * of two pieces, as the spiritual fairy tree, takes the shorter walk.
	 */
	private Object houseOf(PlayerState player)
	{
		Map<Integer, Integer> walkTicks = FACTS.stream()
			.filter(fact -> isKnown(player, fact.getName()))
			.flatMap(piece -> piece.getObjects().stream().map(object -> Map.entry(object,
				remembered(player, Fact.walkTo(piece.getName())).orElse(WALK_INSIDE_THE_HOUSE))))
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, Math::min));
		Set<Integer> furniture = walkTicks.keySet();
		Set<Integer> nexusKeys = Stream.of(VarbitID.class.getFields())
			.filter(field -> field.getName().startsWith(NEXUS_SLOT))
			.map(field -> player.varbit(valueOf(field)))
			.flatMap(key -> Stream.of(key, SECOND_LINE_IN_THE_NEXUS.getOrDefault(key, key)))
			.filter(key -> key > 0)
			.collect(Collectors.toSet());
		Object house = callStatic(PLAYER + "HouseState", "builder");
		call(house, "furniture", furniture);
		call(house, "nexusKeys", nexusKeys);
		call(house, "nexusLines", Map.of());
		call(house, "walkTicks", walkTicks);
		call(house, "source", constant(PLAYER + "HouseState$Source", "SCAN"));
		return call(house, "build");
	}

	private static int valueOf(Field constant)
	{
		try
		{
			return constant.getInt(null);
		}
		catch (IllegalAccessException e)
		{
			throw new IllegalStateException("VarbitID." + constant.getName() + " cannot be read", e);
		}
	}

	/** The player's spellbook, the cape changes left today, and the spellbooks the player may change to. */
	private Object spellbookOf(PlayerState player)
	{
		Object spellbook = callStatic(PLAYER + "Book", "of", player.varbit(VarbitID.SPELLBOOK));
		int capeChangesLeft = CAPE_CHANGES_A_DAY - player.varbit(VarbitID.SB_SWAP_CHECK);
		boolean arceuusUnlocked = player.varbit(VarbitID.ARCEUUS_SPELLBOOK_UNLOCKED) == 1;
		Set<Integer> finished = player.getFinishedQuests();
		return make(PLAYER + "SpellbookState", spellbook, false, capeChangesLeft, arceuusUnlocked,
			finished.contains(Quest.DESERT_TREASURE_I.getId()), finished.contains(Quest.LUNAR_DIPLOMACY.getId()));
	}

	/**
	 * The setting both sides are asked with for an account: every spellbook change for one on another spellbook than
	 * the standard one, none for the others, whose routes were recorded before v2 planned a change.
	 */
	public static ClueHelperConfig.SpellbookChanges spellbookChangesFor(MadeUpAccount account)
	{
		return account.getVarbits().getOrDefault(VarbitID.SPELLBOOK, 0) == 0
			? ClueHelperConfig.SpellbookChanges.OFF : ClueHelperConfig.SpellbookChanges.ALL;
	}

	/**
	 * The Clue Scroll plugin as a clue asks it: some ciphers and anagrams read a var of the player before they say where
	 * they lead, and a cipher its NPC, whose name no route needs.
	 */
	private static ClueScrollPlugin clueScrollPluginOf(MadeUpAccount account)
	{
		NPCComposition anyNpc = answering(NPCComposition.class, (method, arguments) -> method.getReturnType() == int.class ? -1 : null);
		Client client = answering(Client.class, (method, arguments) ->
		{
			switch (method.getName())
			{
				case "getVarbitValue":
					return account.getVarbits().getOrDefault((Integer) arguments[0], 0);
				case "getVarpValue":
					return account.getVarps().getOrDefault((Integer) arguments[0], 0);
				case "getNpcDefinition":
					return anyNpc;
				default:
					throw new IllegalStateException("A clue asks the client for " + method.getName() + ", which nothing answers here");
			}
		});
		ClueScrollPlugin plugin = new ClueScrollPlugin();
		try
		{
			Field clientOfThePlugin = ClueScrollPlugin.class.getDeclaredField("client");
			clientOfThePlugin.setAccessible(true);
			clientOfThePlugin.set(plugin, client);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("The Clue Scroll plugin cannot be given a client", e);
		}
		return plugin;
	}

	private static <T> T answering(Class<T> type, BiFunction<Method, Object[], Object> answer)
	{
		return type.cast(Proxy.newProxyInstance(TheJudge.class.getClassLoader(), new Class<?>[]{type},
			(proxy, method, arguments) -> answer.apply(method, arguments)));
	}

	private Object constant(String type, String name)
	{
		return Stream.of(typeOf(type).getEnumConstants())
			.filter(constant -> ((Enum<?>) constant).name().equals(name))
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("The judge's " + type + " has no " + name));
	}

	private Object make(String type, Object... arguments)
	{
		Constructor<?> constructor = Stream.of(typeOf(type).getConstructors())
			.filter(candidate -> candidate.getParameterCount() == arguments.length)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException(
				"The judge's " + type + " is not made from " + arguments.length + " things"));
		try
		{
			return constructor.newInstance(arguments);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("The judge's " + type + " could not be made", causeOf(e));
		}
	}

	private Object callStatic(String type, String method, Object... arguments)
	{
		return invoke(typeOf(type), null, method, arguments);
	}

	private static Object call(Object target, String method, Object... arguments)
	{
		return invoke(target.getClass(), target, method, arguments);
	}

	private static Object invoke(Class<?> type, Object target, String name, Object... arguments)
	{
		Method method = Stream.of(type.getMethods())
			.filter(candidate -> candidate.getName().equals(name) && candidate.getParameterCount() == arguments.length)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException(
				"The judge's " + type.getName() + " has no " + name + " that takes " + arguments.length + " things"));
		try
		{
			return method.invoke(target, arguments);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("The judge's " + type.getName() + "." + name + " failed", causeOf(e));
		}
	}

	private static Throwable causeOf(ReflectiveOperationException e)
	{
		return e instanceof InvocationTargetException ? e.getCause() : e;
	}

	private Class<?> typeOf(String name)
	{
		try
		{
			return classes.loadClass(name);
		}
		catch (ClassNotFoundException e)
		{
			throw new IllegalStateException("The judge has no class " + name, e);
		}
	}

	/** The judge's search for a route, with its own table of walks: loaded only for the tests that ask a route. */
	private final class RoutePlanner
	{
		private final Object walkTable = callStatic(ROUTE + "WalkTable", "load", RuneLiteAPI.GSON);
		private final Object noTeleportAreas = callStatic(ROUTE + "NoTeleportAreas", "load");
		private final Object stepResolver = stepResolver();
		private final int noNode = (int) staticField(ROUTE + "WalkTable", NO_NODE);

		/** Nothing weighed for what a move uses up, no stop forced before the Wilderness or Entrana. */
		private Object settingsFor(MadeUpAccount account, boolean allowed)
		{
			Object settings = callStatic(ROUTE + "PlannerSettings", "builder");
			call(settings, "spellbookChanges", constant("com.cluehelper.SpellbookChanges", spellbookChangesFor(account).name()));
			call(settings, "saveConsumables", constant("com.cluehelper.SaveConsumables", "OFF"));
			call(settings, "bankEdge", allowed);
			call(settings, "bankBeforeWilderness", false);
			call(settings, "bankBeforeEntrana", false);
			return call(settings, "build");
		}

		private int nodeOf(WorldPoint tile)
		{
			return (int) call(walkTable, "node", tile);
		}

		private WorldPoint nearestStart(WorldPoint tile)
		{
			return IntStream.range(0, (int) call(walkTable, "nodeCount"))
				.mapToObj(node -> (WorldPoint) call(walkTable, "tile", node))
				.filter(start -> start.getPlane() == tile.getPlane())
				.min(Comparator.comparingInt(start -> start.distanceTo2D(tile)))
				.orElseThrow();
		}

		private Question questionOf(PlayerState player, ClueScrollPlugin clueScrollPlugin, Client client, ClueHelperConfig config, boolean isToDepositFirst)
		{
			Object step = call(stepResolver, "resolve", clueScrollPlugin.getClue(), clueScrollPlugin);
			Object judged = playerOf(player, read("getWatchedVarbits", player::varbit), read("getWatchedVarps", player::varp));
			call(judged, "missingQuestPoints", player.getSeenNow().contains(QUEST_CAPE_EARNED) ? 0 : ONE);
			call(judged, "lockedMusicTracks", player.getSeenNow().contains(MUSIC_CAPE_EARNED) ? 0 : ONE);
			Object withTheBank = call(judged, "build");
			Object input = inputFor(step, judged, settingsFor(config, isToDepositFirst));
			call(input, "banked", withTheBank);
			call(input, "required", requiredBy(step, player, withTheBank, client));
			call(input, "nowMinutes", player.getMinuteNow());
			return new Question((String) call(step, "getKey"), () ->
			{
				WorldPoint start = nearestStart(player.getTile());
				call(input, "start", startAt(start));
				return new LiveAnswer(start, planned(input, TheJudge::inTheJudgesWords));
			});
		}

		/** Of every var the judge's data names. */
		private Map<Integer, Integer> read(String watched, Function<Integer, Integer> valueOf)
		{
			return Stream.of(catalog, walkTable)
				.flatMap(asking -> ((Collection<?>) call(asking, watched)).stream())
				.map(Integer.class::cast)
				.distinct()
				.collect(Collectors.toMap(Function.identity(), valueOf));
		}

		/** The same settings the plugin has. What a move uses up is not weighed. */
		private Object settingsFor(ClueHelperConfig config, boolean isToDepositFirst)
		{
			ClueHelperConfig.SpellbookChanges changes = config.allowedSpellbookChanges();
			ClueHelperConfig.AvoidWilderness avoided = config.avoidWilderness();
			Object settings = callStatic(ROUTE + "PlannerSettings", "builder");
			call(settings, "spellbookChanges", constant("com.cluehelper.SpellbookChanges",
				changes == ClueHelperConfig.SpellbookChanges.SPELLBOOK_SWAP ? "SWAP_ONLY" : changes.name()));
			call(settings, "saveConsumables", constant("com.cluehelper.SaveConsumables", "OFF"));
			call(settings, "bankEdge", config.useTheBank());
			call(settings, "avoidWilderness", avoided != ClueHelperConfig.AvoidWilderness.NEVER);
			call(settings, "stopWildernessClues", avoided == ClueHelperConfig.AvoidWilderness.ALWAYS);
			call(settings, "bankBeforeWilderness", isToDepositFirst);
			call(settings, "bankBeforeEntrana", isToDepositFirst);
			return call(settings, "build");
		}

		/** The items the step asks for. A bonus it asks is left out: the judge has a route only once it is given the gear for one. */
		private Object requiredBy(Object step, PlayerState player, Object withTheBank, Client client)
		{
			IntFunction<Object> stashUnit = object -> constant("com.cluehelper.memory.StashMemory$State",
				player.varbit(client.getObjectDefinition(object).getVarbitId()) == 0 ? "NONE"
					: remembered(player, STASH_UNIT + object).orElse(1) > 0 ? "FILLED" : "EMPTY");
			BiFunction<Object, Object, Object> noGear = (bonus, items) -> Map.of();
			Supplier<Object> owned = () -> callStatic(ROUTE + "StepNeeds", "ownedItemIds", withTheBank, withTheBank);
			Predicate<Quest> isFinished = quest -> player.getFinishedQuests().contains(quest.getId());
			Supplier<WorldPoint> tile = player::getTile;
			Object required = call(make(ROUTE + "StepNeeds", client, stashUnit, noGear, owned, isFinished, tile), "of", step);
			List<?> items = ((List<?>) call(required, "getNeeds")).stream()
				.filter(need -> !((String) call(need, "getName")).startsWith(A_BONUS))
				.collect(Collectors.toList());
			return call(call(call(required, "toBuilder"), "needs", items), "build");
		}

		private Answer route(MadeUpAccount account, ClueScroll clue, WorldPoint start)
		{
			return planned(inputFor(account, clue, start, settingsFor(account, false)), TheJudge::nameOf);
		}

		private Answer routeWithTheBank(MadeUpAccount account, ClueScroll clue, WorldPoint start)
		{
			Object input = inputFor(account, clue, start, settingsFor(account, true));
			call(input, "banked", call(playerAt(account, start), "build"));
			return planned(input, TheJudge::nameOf);
		}

		private Object inputFor(MadeUpAccount account, ClueScroll clue, WorldPoint start, Object settings)
		{
			Object step = call(stepResolver, "resolve", clue, clueScrollPluginOf(account));
			Object input = inputFor(step, playerAt(account, start), settings);
			call(input, "required", staticField(ROUTE + "RequiredItems", "NONE"));
			call(input, "nowMinutes", NOW);
			call(input, "start", startAt(start));
			return input;
		}

		/** The judge's question, as a builder: its player has nothing banked, so that only a stop gives what is. */
		private Object inputFor(Object step, Object player, Object settings)
		{
			call(player, "bank", Map.of());
			call(player, "groupStorage", Map.of());
			Object input = callStatic(ROUTE + "PlanInput", "builder");
			call(input, "step", step);
			call(input, "player", call(player, "build"));
			call(input, "engine", engine);
			call(input, "catalog", catalog);
			call(input, "table", walkTable);
			call(input, "noTeleport", noTeleportAreas);
			call(input, "settings", settings);
			return input;
		}

		private Object startAt(WorldPoint tile)
		{
			return callStatic(ROUTE + "PlanStart", "atNode", walkTable, nodeOf(tile));
		}

		private Answer planned(Object input, Function<Object, String> nameOfALeg)
		{
			Object plan = callStatic(ROUTE + "Planner", "plan", call(input, "build"));
			Object best = call(plan, "getBest");
			return best != null ? new Answer(routeOf(best, nameOfALeg), null) : new Answer(null, whyNoRoute(plan));
		}
	}

	/** What the judge says beside a plan without a route: its note, its danger and what the step asks. */
	private static String whyNoRoute(Object plan)
	{
		return Stream.concat(
				Stream.of((String) call(plan, "getNote"), (String) call(plan, "getDanger")),
				((List<?>) call(plan, "getRequirementNotes")).stream().map(Object::toString))
			.filter(said -> said != null && !said.isEmpty())
			.collect(Collectors.joining("; "));
	}

	private static Route routeOf(Object route, Function<Object, String> nameOfALeg)
	{
		List<Leg> legs = ((List<?>) call(route, "getLegs")).stream().map(leg -> legOf(leg, nameOfALeg.apply(leg))).collect(Collectors.toList());
		List<Withdrawal> withdrawn = ((List<?>) call(route, "getWithdraw")).stream()
			.map(use -> new Withdrawal(call(use, "getContainer").toString(), (int) call(use, "getItemId"), (int) call(use, "getQuantity")))
			.collect(Collectors.toList());
		return new Route((int) call(route, "getHalfTicks"), legs, withdrawn);
	}

	private static String nameOf(Object leg)
	{
		Object row = call(leg, "getRow");
		return row == null ? null : (String) call(row, "getName");
	}

	/** A fairy ring's place too, which its name leaves out. */
	private static String inTheJudgesWords(Object leg)
	{
		return call(leg, "getRow") == null ? null : (String) call(leg, "describe");
	}

	private static Leg legOf(Object leg, String name)
	{
		return new Leg(
			call(leg, "getKind").toString(),
			name,
			(WorldPoint) call(leg, "getFrom"),
			(WorldPoint) call(leg, "getTo"),
			(int) call(leg, "getHalfTicks"));
	}

	private Object staticField(String type, String name)
	{
		try
		{
			return typeOf(type).getField(name).get(null);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("The judge's " + type + " has no " + name, e);
		}
	}

	/** How to go to the clue in hand, asked for the player in the client. */
	@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
	public static final class Question
	{
		/** What the judge's own lists know the step by. */
		@Getter
		private final String key;
		private final Supplier<LiveAnswer> search;

		/** Takes up to two seconds, on any thread. */
		public LiveAnswer answer()
		{
			return search.get();
		}
	}

	@Value
	public static class LiveAnswer
	{
		/** The player's tile, or the one nearest to it that the judge can start from. */
		WorldPoint askedFrom;
		Answer answer;
	}

	/** The judge's route, or what it says where it has none. */
	@Value
	public static class Answer
	{
		/** Null where the judge finds no route. */
		Route route;
		/** Empty where the judge has no route and says nothing. Null with a route. */
		String whyNoRoute;
	}

	/** A route as the judge gives it, on the judge's own times. */
	@Value
	public static class Route
	{
		int halfTicks;
		List<Leg> legs;
		/** What the judge takes at its bank stop. Empty on a route without one. */
		List<Withdrawal> withdrawn;
	}

	/** An item the judge takes at its bank stop. */
	@Value
	public static class Withdrawal
	{
		/** The judge's own word: BANK or GROUP_STORAGE. */
		String from;
		int item;
		int quantity;
	}

	/** One piece of the judge's route: a walk, or what its kind names. */
	@Value
	public static class Leg
	{
		/** The judge's own word: WALK, TELEPORT, FAIRY_RING, WILDERNESS_EXIT, BANK and others. */
		String kind;
		/** What is clicked. Null on a walk. */
		String name;
		WorldPoint from;
		WorldPoint to;
		int halfTicks;
	}

	/** Loads the plugin's own packages from the judge's jar, never from v2, and everything else as usual. */
	/** A teleport as the judge's catalog names it. */
	@Value
	public static class Teleport
	{
		String name;
		WorldPoint destination;
	}

	private static final class OwnClassesFirst extends URLClassLoader
	{
		private static final String PLUGIN_PACKAGES = "com.cluehelper.";

		private OwnClassesFirst(URL jar)
		{
			super(new URL[]{jar}, TheJudge.class.getClassLoader());
		}

		@Override
		protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException
		{
			if (!name.startsWith(PLUGIN_PACKAGES))
			{
				return super.loadClass(name, resolve);
			}
			synchronized (getClassLoadingLock(name))
			{
				Class<?> loaded = findLoadedClass(name);
				return loaded != null ? loaded : findClass(name);
			}
		}

		@Override
		public URL getResource(String name)
		{
			URL own = findResource(name);
			return own != null ? own : super.getResource(name);
		}
	}
}
