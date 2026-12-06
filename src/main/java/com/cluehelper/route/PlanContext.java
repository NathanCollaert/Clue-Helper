package com.cluehelper.route;

import com.cluehelper.*;
import com.cluehelper.memory.StashMemory;
import com.cluehelper.player.*;
import com.cluehelper.step.*;
import com.cluehelper.transport.*;
import java.util.*;
import lombok.AccessLevel;
import lombok.experimental.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.plugins.cluescrolls.clues.item.*;
import static java.util.stream.Collectors.*;

@FieldDefaults(level = AccessLevel.PACKAGE)
final class PlanContext
{
	static final int NOT_BANKED = 0;
	static final int BANKED = 1;
	/** Arrival to the next transport's first click, items aside: 4 ticks, as measured at bank stops. */
	private static final int BANK_STOP_HALF_TICKS = 8;
	/** Per item stack withdrawn, worn or deposited at the bank. */
	static final int WITHDRAW_HALF_TICKS = 4;
	private static final int PIN_HALF_TICKS = 8;
	/**
	 * Ranking only, per teleport or fairy ring: routes about a tick apart go the way with fewer teleports, the same way each
	 * time.
	 */
	static final int TELEPORT_TIE_HALF_TICKS = 2;
	/** Ranking only, in half-ticks: what using something up on a transport of each category weighs. */
	private static final Map<Category, Integer> USE_UP_FEES = Tables.byKey("use-up fees", Category::valueOf, row -> row.id(0));
	/** Ranking only, on Scarcity: an item's or charge's last use; the second last weighs half of it, and so on. */
	static final int LAST_USE_HALF_TICKS = 60;
	/** Ranking only: the route leaves you on another book with no way back left today; also caps an estimated way back. */
	private static final int STRAND_PENALTY_HALF_TICKS = 120;
	/** One more click when the withdraw list needs more slots than are free. */
	static final int DEPOSIT_FIRST_HALF_TICKS = 2;
	private static final OriginClass[] ABSTRACT_CLASSES = {OriginClass.WILD0, OriginClass.WILD20, OriginClass.WILD30, OriginClass.POH};

	final PlanInput in;
	final WalkTable table;
	final int start;
	final int goal;
	final int pohNode;
	private final int abstractBase;
	private final List<WorldPoint> extraTiles = new ArrayList<>();
	private final Map<WorldPoint, Integer> extraNodes = new HashMap<>();
	private OriginClass[] classes;
	private final Map<String, LowerBound> lowerBounds = new HashMap<>();
	/** By book and bank state: from each node, the half-ticks back to the home book through located changes. */
	private final Map<String, int[]> waysBack = new HashMap<>();

	final PlanResources resources = new PlanResources();
	final TransportOptions[] options = new TransportOptions[2];
	/** By bank state: after a bank stop a gate may also take a stored item, such as a knife for a web. */
	final WalkGates[] gates = new WalkGates[2];
	/** Books a route may change to; always holds the start book. */
	final Set<Book> expanded = EnumSet.noneOf(Book.class);
	final Book startBook;
	final Book homeBook;
	final boolean startPending;
	/** Every target of the step, or of one of its stages, is in the Wilderness: avoiding it would leave no way there. */
	final boolean onlyInWilderness;
	final boolean avoidsWilderness;
	final boolean banksBeforeWilderness;
	/** Over the Wilderness risk limit, with the target there: a bank stop comes first. */
	private final boolean depositsFirst;
	/** Already too heavy for the step's way in: a bank stop comes first, where the guide says what to leave. */
	private final boolean tooHeavy;
	final int bankStopHalfTicks;
	final RequiredItems.Verdict required;
	final int[] requiredWithdraw;
	/** By target node: what a part's act wants worn (Ghommal's +100 melee strength), on the player on arrival there. */
	private final Map<Integer, RequiredItems.Verdict> stageNeeds = new HashMap<>();
	private final List<RequiredItems.Verdict> missingEverywhere = new ArrayList<>();
	/** Stage target nodes that must be reached on a given book. */
	private final Map<Integer, Book> stageBooks = new HashMap<>();
	/** The book a task done anywhere needs (Sherlock's enchanting): the route reaches its last target on it; or null. */
	private Book anywhereBook;
	private final int[] stageWithdraw;
	private byte[] bankUsable;
	private boolean[] bankItemUses;
	private List<TransportOptions.Teleport> storedItemRides;

	PlanContext(PlanInput in)
	{
		this.in = in;
		this.table = in.getTable();
		int t = table.nodeCount();
		start = t;
		abstractBase = t + 1;
		goal = abstractBase + ABSTRACT_CLASSES.length;
		pohNode = table.node(PositionRules.POH_NODE);
		SpellbookState book = in.getPlayer().getSpellbook();
		startPending = book != null && book.isPendingRevert() && in.getRevertTicksLeft() > 0 && book.getBook() != Book.LUNAR;
		startBook = book == null || book.getBook() == null ? Book.STANDARD : book.isPendingRevert() && !startPending ? Book.LUNAR : book.getBook();
		homeBook = book != null && book.isPendingRevert() ? Book.LUNAR : startBook;
		boolean targetInWilderness = in.getStep().getTargets().stream().anyMatch(this::isWilderness)
			|| in.getStep().getStages().stream().anyMatch(stage -> stage.getTiles().stream().anyMatch(this::isWilderness));
		onlyInWilderness = allInWilderness(in.getStep().getTargets())
			|| in.getStep().getStages().stream().anyMatch(stage -> allInWilderness(stage.getTiles()));
		avoidsWilderness = in.getSettings().isAvoidWilderness() && !onlyInWilderness && !startsInWilderness(in.getStart());
		banksBeforeWilderness = BookScrolls.banksFirst(in.getSettings(), in.getBanked());
		depositsFirst = banksBeforeWilderness && targetInWilderness && !startsInWilderness(in.getStart());
		options[NOT_BANKED] = new TransportOptions(this, in.getPlayer(), NOT_BANKED);
		tooHeavy = in.getSettings().isBankEdge() && in.getBanked() != null && tooHeavyToGoIn(in);
		if (in.getSettings().isBankEdge() && in.getBanked() != null)
		{
			options[BANKED] = new TransportOptions(this, in.getBanked(), BANKED);
			gates[BANKED] = new WalkGates(table, in.getBanked(), in.getEngine(), in.getNowMinutes());
		}
		gates[NOT_BANKED] = new WalkGates(table, in.getPlayer(), in.getEngine(), in.getNowMinutes());
		bankStopHalfTicks = BANK_STOP_HALF_TICKS + (in.isPinPending() ? PIN_HALF_TICKS : 0);
		PlayerSnapshot bankedPlayer = options[BANKED] == null ? null : in.getBanked();
		Set<RequiredItems.Need> atStages = placeBooksAndJudgeStageNeeds(bankedPlayer);
		required = in.getRequired().toBuilder()
			.needs(in.getRequired().getNeeds().stream().filter(need -> !atStages.contains(need)).collect(toList()))
			.staves(in.getEngine().getRunes().staves())
			.build().judge(in.getPlayer(), bankedPlayer);
		requiredWithdraw = TransportOptions.ids(required.getWithdraw());
		stageWithdraw = stageNeeds.values().stream().flatMap(verdict -> verdict.getWithdraw().stream()).mapToInt(ItemUse::getItemId)
			.distinct().sorted().toArray();
		expandBooks();
	}

	RowAvailability judge(CatalogRow row, PlayerSnapshot player)
	{
		return in.getEngine().judge(row, player, in.getNowMinutes());
	}

	RowAvailability judge(String name, Requirements requirements, PlayerSnapshot player)
	{
		return judge(CatalogRow.builder().name(name).requirements(requirements).build(), player);
	}

	/**
	 * Places each stage's book, and returns the needs some stage wants on arrival (a part's worn gear, Sherlock's task
	 * items); each such stage's verdict is kept by its target nodes. A stage done anywhere has no node, so its needs stay
	 * the step's, carried from the start. Stage by stage, books first, as extra nodes are numbered in the order asked.
	 */
	private Set<RequiredItems.Need> placeBooksAndJudgeStageNeeds(PlayerSnapshot bankedPlayer)
	{
		Set<RequiredItems.Need> atStages = new HashSet<>();
		for (Stage stage : in.getStep().getStages())
		{
			placeBook(stage);
			List<RequiredItems.Need> wanted = in.getRequired().getNeeds().stream()
				.filter(need -> stage.getWorn().contains(need.getName()) || stage.isTakesStepItems() && need.isStepItem())
				.collect(toList());
			if (wanted.isEmpty() || stage.getTiles().isEmpty())
			{
				continue;
			}
			atStages.addAll(wanted);
			List<RequiredItems.Verdict> verdicts = new ArrayList<>();
			for (WorldPoint tile : stage.getTiles())
			{
				List<RequiredItems.Need> here = withPlaceUses(wanted, stage.getUses().getOrDefault(tile, List.of()));
				RequiredItems needs = in.getRequired().toBuilder().stash(StashMemory.State.NONE).needs(here)
					.staves(in.getEngine().getRunes().staves()).build();
				RequiredItems.Verdict verdict = needs.judge(in.getPlayer(), bankedPlayer);
				stageNeeds.put(nodeAt(tile), verdict);
				verdicts.add(verdict);
			}
			if (verdicts.stream().allMatch(verdict -> !verdict.getMissing().isEmpty()))
			{
				missingEverywhere.addAll(verdicts);
			}
		}
		return atStages;
	}

	private void placeBook(Stage stage)
	{
		if (stage.getBook() != null)
		{
			stage.getTiles().forEach(tile -> stageBooks.put(nodeAt(tile), stage.getBook()));
			anywhereBook = stage.getTiles().isEmpty() ? stage.getBook() : anywhereBook;
		}
	}

	/** A need a place takes another item for is that item there (pure essence for fragments). */
	private static List<RequiredItems.Need> withPlaceUses(List<RequiredItems.Need> wanted, List<StepIndex.Alternative> uses)
	{
		List<RequiredItems.Need> here = new ArrayList<>();
		for (RequiredItems.Need need : wanted)
		{
			StepIndex.Alternative use = uses.stream().filter(u -> need.getRequirement().fulfilledBy(u.getInstead())).findFirst().orElse(null);
			if (use == null)
			{
				here.add(need);
				continue;
			}
			ItemRequirement[] groups = use.getAll().stream()
				.map(ids -> StepNeeds.anyOf(use.getName(), ids))
				.toArray(ItemRequirement[]::new);
			here.add(new RequiredItems.Need(use.getName(), ItemRequirements.all(use.getName(), groups), need.isStepItem()));
		}
		return here;
	}

	/** A stage none of whose places has its items, by its places' verdicts, each once: noted, and the plan stops. */
	List<RequiredItems.Verdict> stageVerdicts()
	{
		return List.copyOf(new LinkedHashSet<>(missingEverywhere));
	}

	/** The book a route must be on to arrive at this stage node, or null. */
	Book stageBook(int node)
	{
		return stageBooks.get(node);
	}

	Book anywhereBook()
	{
		return anywhereBook;
	}

	/** A stage tile whose items are owned nowhere while another place's are: routes skip it. */
	boolean lacksItems(WorldPoint tile)
	{
		RequiredItems.Verdict verdict = stageNeeds.get(nodeAt(tile));
		return verdict != null && !verdict.getMissing().isEmpty();
	}

	/** A stage whose gear is in the bank can't be done before a bank stop; gear owned nowhere stops the plan instead. */
	boolean stageNeedsBank(int node, int bankState)
	{
		RequiredItems.Verdict verdict = stageNeeds.get(node);
		return verdict != null && verdict.isFromBank() && bankState != BANKED;
	}

	int[] stageWithdraw(int node, int bankState)
	{
		RequiredItems.Verdict verdict = stageNeeds.get(node);
		return verdict == null || verdict.isCarried() || bankState != BANKED ? IntList.EMPTY : TransportOptions.ids(verdict.getWithdraw());
	}

	/** Every stage's bank items, taken at the bank stop as a web's knife is. */
	int[] stageWithdraw()
	{
		return stageWithdraw;
	}

	boolean arrivesWithoutBank()
	{
		return !depositsFirst && !tooHeavy && !required.isFromBank();
	}

	/** Arriving at this target, of any leg: the book is deposited first only where the target is in the Wilderness. */
	boolean depositsBefore(int node)
	{
		WorldPoint at = tile(node);
		return depositsFirst && (at == null || isWilderness(at));
	}

	boolean arrivesWithoutBank(int node)
	{
		return !depositsBefore(node) && !tooHeavy && !required.isFromBank();
	}

	/** Not yet in or on the way in, whose weight limit the player is at or over. */
	private static boolean tooHeavyToGoIn(PlanInput in)
	{
		StepIndex.WayIn way = in.getStep().getData().getWayIn();
		WorldPoint at = in.getStart() == null ? null : in.getStart().getTile();
		return way != null && way.getMaxWeight() > 0 && in.getPlayer().getWeight() >= way.getMaxWeight()
			&& at != null && !way.isInside(at) && !way.isPartWay(at);
	}

	/** After a bank stop with nothing withdrawn yet, these are the only nodes worth walking or teleporting to. */
	boolean usesBankItems(int node)
	{
		TransportOptions banked = options[BANKED];
		if (banked == null)
		{
			return false;
		}
		if (bankItemUses == null)
		{
			bankItemUses = new boolean[nodeCount()];
			banked.fairyEntries.forEach((at, entry) -> bankItemUses[at] |= entry.withdraw.length > 0
				|| banked.fairyLandings.stream().anyMatch(landing -> landing.withdraw.length > 0));
			banked.changes.forEach((at, changes) -> changes.forEach(change -> bankItemUses[at] |= change.withdraw.length > 0));
			banked.located.forEach((at, rides) -> rides.forEach(ride -> bankItemUses[at] |= ride.withdraw.length > 0));
		}
		return node < bankItemUses.length && bankItemUses[node];
	}

	/** The banked rides that take stored items, such as the ghost captain's boat and its amulet. */
	List<TransportOptions.Teleport> storedItemRides()
	{
		TransportOptions banked = options[BANKED];
		if (banked == null)
		{
			return List.of();
		}
		if (storedItemRides == null)
		{
			storedItemRides = banked.located.values().stream().flatMap(List::stream).filter(ride -> ride.withdraw.length > 0)
				.collect(toUnmodifiableList());
		}
		return storedItemRides;
	}

	boolean isUsableBank(int node)
	{
		if (!isTableNode(node))
		{
			return false;
		}
		if (bankUsable == null)
		{
			bankUsable = new byte[table.nodeCount()];
		}
		if (bankUsable[node] == 0)
		{
			PlayerSnapshot judgedAt = in.getPlayer().toBuilder().wildernessLevel(0).build();
			boolean usable = table.banks(node).stream()
				.anyMatch(bank -> judge(bank.getName(), bank.getRequirements(), judgedAt).isAvailable());
			bankUsable[node] = (byte) (usable ? 1 : 2);
		}
		return bankUsable[node] == 1;
	}

	int nodeCount()
	{
		return goal + 1 + extraTiles.size();
	}

	int abstractNode(OriginClass origin)
	{
		for (int i = 0; i < ABSTRACT_CLASSES.length; i++)
		{
			if (ABSTRACT_CLASSES[i] == origin)
			{
				return abstractBase + i;
			}
		}
		return WalkTable.NO_NODE;
	}

	OriginClass abstractClass(int node)
	{
		return node >= abstractBase && node < goal ? ABSTRACT_CLASSES[node - abstractBase] : null;
	}

	boolean isTableNode(int node)
	{
		return node < table.nodeCount();
	}

	/** A tile off the walk table gets an extra node, which only start legs and teleports reach. */
	int nodeAt(WorldPoint tile)
	{
		int node = table.node(tile);
		if (node != WalkTable.NO_NODE)
		{
			return node;
		}
		return extraNodes.computeIfAbsent(tile, k ->
		{
			extraTiles.add(k);
			return goal + extraTiles.size();
		});
	}

	WorldPoint tile(int node)
	{
		if (isTableNode(node))
		{
			return table.tile(node);
		}
		if (node == start)
		{
			return in.getStart().getTile();
		}
		return node > goal ? extraTiles.get(node - goal - 1) : null;
	}

	/** Where the player stands at the node: a table node's own tile can be an NPC's or an object's, off the walkable floor. */
	/** The bank state that sees the most: banked when the bank is planned with, else what is carried. */
	int widestBankState()
	{
		return options[BANKED] != null ? BANKED : NOT_BANKED;
	}

	WorldPoint standTile(int node)
	{
		WorldPoint placed = isTableNode(node) ? table.placed(node) : null;
		return placed != null ? placed : tile(node);
	}

	/** Call once every node exists, after the targets are added. */
	void freezeNodes()
	{
		classes = new OriginClass[nodeCount()];
		for (int node = 0; node < classes.length; node++)
		{
			WorldPoint tile = tile(node);
			classes[node] = tile == null ? OriginClass.WILD0 : OriginClass.of(tile, in.getNoTeleport());
		}
	}

	OriginClass originClass(int node)
	{
		return classes[node];
	}

	LowerBound lowerBound(int[] targets)
	{
		return lowerBounds.computeIfAbsent(Arrays.toString(targets), k -> new LowerBound(this, targets));
	}

	boolean forbidden(int node)
	{
		return avoidsWilderness && classes[node].isWilderness();
	}

	/** Already inside, the way out may take the Wilderness' own obelisks and levers. */
	private boolean startsInWilderness(PlanStart start)
	{
		return start != null && start.getTile() != null && isWilderness(start.getTile());
	}

	private boolean allInWilderness(List<WorldPoint> tiles)
	{
		return !tiles.isEmpty() && tiles.stream().allMatch(this::isWilderness);
	}

	boolean isWilderness(WorldPoint tile)
	{
		return OriginClass.of(tile, in.getNoTeleport()).isWilderness();
	}

	/** Changes are a setting, and a teleport must be able to follow. */
	boolean changesAllowed(OriginClass origin)
	{
		return in.getSettings().getSpellbookChanges() == SpellbookChanges.ALL && origin.allowsTeleports();
	}

	/** Not while the route is still in someone else's house: the furniture judged is the player's own. */
	boolean houseUsable(int node, int hasTransport)
	{
		return node != pohNode || hasTransport == 1 || !in.isForeignHouseStart();
	}

	/** The half-ticks of dialling saved on the ring's Last-destination option, which goes there in one click. */
	int lastRingDiscount(CatalogRow landing)
	{
		String last = in.getPlayer().getLastFairyRing();
		boolean lastDialled = last != null && landing.getCode() != null && last.equals(landing.getCode().replace("-", ""));
		return lastDialled ? 2 * landing.getMenuTicks() : 0;
	}

	/**
	 * Ranking only: its category's fee for a transport that uses anything up, so a free one about as fast wins; on Scarcity
	 * also more the fewer uses of an item or charge are left, so a last tablet only goes where it saves real time.
	 */
	int priceHalfTicks(Category category, boolean usesUp, List<Integer> usesLeft)
	{
		SaveConsumables save = in.getSettings().getSaveConsumables();
		if (save == SaveConsumables.OFF || !usesUp && usesLeft.isEmpty())
		{
			return 0;
		}
		int scarcity = save != SaveConsumables.SCARCITY ? 0
			: usesLeft.stream().mapToInt(left -> LAST_USE_HALF_TICKS / Math.max(1, left)).sum();
		return USE_UP_FEES.get(category) + scarcity;
	}

	/** What the player owns, carried and, when the bank counts, banked. */
	PlayerSnapshot owner()
	{
		return in.getBanked() != null ? in.getBanked() : in.getPlayer();
	}

	/** Ranking only: the cheapest way back to the home book from where the route ends, by a cape change left today or a located change. */
	int strandHalfTicks(Book book, int node, int bankState, int capeUsesSpent)
	{
		if (book == homeBook)
		{
			return 0;
		}
		int back = Math.min(STRAND_PENALTY_HALF_TICKS, wayBack(book, bankState)[node]);
		TransportOptions.Change cape = options[bankState].cape;
		SpellbookState state = in.getPlayer().getSpellbook();
		int usesLeft = state == null ? 0 : state.getCapeChangesLeft();
		if (cape != null && capeUsesSpent + 1 <= usesLeft)
		{
			back = Math.min(back, cape.halfTicks + cape.priceHalfTicks);
		}
		return back;
	}

	/**
	 * From each node on the book: the cheapest walk, or teleport castable on it and walk, to a change that lands on the home
	 * book, or on Standard where a second change goes home; with each change's time and fee.
	 */
	private int[] wayBack(Book book, int bankState)
	{
		String key = book + "|" + bankState;
		int[] known = waysBack.get(key);
		if (known != null)
		{
			return known;
		}
		TransportOptions o = options[bankState];
		int[] seed = new int[nodeCount()];
		Arrays.fill(seed, LowerBound.UNREACHABLE);
		for (List<TransportOptions.Change> here : o.changes.values())
		{
			for (TransportOptions.Change c : here)
			{
				Book toggles = c.change.getToggles();
				Book lands = toggles == null ? homeBook : toggles == book ? Book.STANDARD : toggles;
				int onward = lands == homeBook ? 0
					: lands == Book.STANDARD && book != Book.STANDARD ? wayBack(Book.STANDARD, bankState)[c.node] : LowerBound.UNREACHABLE;
				seed[c.node] = Math.min(seed[c.node], c.halfTicks + c.priceHalfTicks + onward);
			}
		}
		int[] walk = LowerBound.walkTo(this, seed);
		int teleport = o.teleports.stream().filter(tele -> tele.book == null || tele.book == book)
			.mapToInt(tele -> tele.halfTicks + tele.priceHalfTicks + walk[tele.node]).min().orElse(LowerBound.UNREACHABLE);
		for (int n = 0; n < walk.length; n++)
		{
			walk[n] = Math.min(walk[n], teleport);
		}
		waysBack.put(key, walk);
		return walk;
	}

	private void expandBooks()
	{
		expanded.add(startBook);
		if (startPending)
		{
			expanded.add(Book.LUNAR);
		}
		SpellbookChanges allowed = in.getSettings().getSpellbookChanges();
		if (allowed != SpellbookChanges.ALL)
		{
			return;
		}
		TransportOptions widest = options[widestBankState()];
		Set<Book> reachable = EnumSet.noneOf(Book.class);
		SpellbookState state = in.getPlayer().getSpellbook();
		for (TransportOptions o : options)
		{
			if (o == null)
			{
				continue;
			}
			if (o.cape != null && state != null)
			{
				reachable.addAll(state.usableBooks());
			}
			for (List<TransportOptions.Change> changes : o.changes.values())
			{
				for (TransportOptions.Change located : changes)
				{
					if (located.change.getToggles() != null)
					{
						reachable.add(located.change.getToggles());
					}
					else if (state != null)
					{
						reachable.addAll(state.usableBooks());
					}
					reachable.add(Book.STANDARD);
				}
			}
		}
		for (Book book : reachable)
		{
			if (widest.teleports.stream().anyMatch(tele -> tele.book == book))
			{
				expanded.add(book);
			}
		}
	}

	/** How many catalog teleports use the items. */
	int versatility(int[] itemIds)
	{
		Map<Integer, Integer> rowsPerItem = in.getCatalog().getRowsPerItem();
		return Arrays.stream(itemIds).map(id -> rowsPerItem.getOrDefault(id, 0)).sum();
	}

	/** What a route spends: items, charges, cooldowns and cape uses, each with the units available before and after a bank stop. */
	static final class PlanResources
	{
		/** Assumed: no route uses one resource more often than this. */
		private static final int MOST_USES_PER_ROUTE = 8;

		final Map<String, Integer> ids = new LinkedHashMap<>();
		final List<int[]> available = new ArrayList<>();
		final List<Integer> mostPerUse = new ArrayList<>();
		@PackagePrivate
		int cape = -1;

		int item(int itemId, PlayerSnapshot player, int bankState)
		{
			return set("item:" + itemId, bankState, owned(player, itemId));
		}

		int charge(int itemId, PlayerSnapshot player, int bankState)
		{
			return set("charge:" + itemId, bankState, chargesLeft(player, itemId));
		}

		static int owned(PlayerSnapshot player, int itemId)
		{
			int have = 0;
			for (Container container : Container.values())
			{
				have += player.count(container, itemId);
			}
			return have;
		}

		static int chargesLeft(PlayerSnapshot player, int itemId)
		{
			Charge charge = player.getCharges().get(itemId);
			int perItem = charge == null ? 1 : Math.max(0, charge.getCharges());
			int held = player.carried(itemId) + player.stored(itemId);
			return Math.max(1, held) * perItem;
		}

		int once(String key, int bankState)
		{
			return set(key, bankState, 1);
		}

		int capeUses(int left, int bankState)
		{
			cape = set("cape", bankState, left);
			return cape;
		}

		int available(int resource, int bankState)
		{
			return available.get(resource)[bankState];
		}

		void used(int resource, int units)
		{
			mostPerUse.set(resource, Math.max(mostPerUse.get(resource), units));
		}

		boolean tracked(int resource)
		{
			int most = Math.max(available.get(resource)[0], available.get(resource)[1]);
			return resource == cape || most < MOST_USES_PER_ROUTE * mostPerUse.get(resource);
		}

		private int set(String key, int bankState, int units)
		{
			Integer id = ids.get(key);
			if (id == null)
			{
				id = ids.size();
				ids.put(key, id);
				available.add(new int[2]);
				mostPerUse.add(0);
			}
			available.get(id)[bankState] = Math.max(available.get(id)[bankState], units);
			return id;
		}
	}
}
