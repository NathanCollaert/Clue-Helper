package com.cluehelper.campaign;

import com.cluehelper.PlanReplay;
import com.cluehelper.step.SubStep;
import com.cluehelper.guide.SubSteps;
import com.cluehelper.memory.StashMemory;
import com.cluehelper.player.Loadouts;
import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.player.RuneModel;
import com.cluehelper.route.GearPicker;
import com.cluehelper.route.NoTeleportAreas;
import com.cluehelper.route.Plan;
import com.cluehelper.route.PlanInput;
import com.cluehelper.route.PlannerSettings;
import com.cluehelper.route.PlanStart;
import com.cluehelper.route.Planner;
import com.cluehelper.route.Ground;
import com.cluehelper.route.LoadedScene;
import com.cluehelper.route.WalkCosts;
import com.cluehelper.route.WorldMap;
import com.cluehelper.route.SceneFiles;
import com.cluehelper.route.StepNeeds;
import com.cluehelper.route.WalkGates;
import com.cluehelper.route.WalkTable;
import com.cluehelper.route.WildernessRisk;
import com.cluehelper.step.CoreClues;
import com.cluehelper.route.StageTarget;
import com.cluehelper.step.Stages;
import com.cluehelper.step.Step;
import com.cluehelper.step.StepIndex;
import com.cluehelper.step.StepResolver;
import com.cluehelper.transport.AvailabilityEngine;
import com.cluehelper.transport.Catalog;
import com.google.gson.Gson;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.Builder;
import lombok.Value;
import lombok.With;
import net.runelite.api.Client;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;
import net.runelite.client.plugins.cluescrolls.clues.SkillChallengeClue;
import net.runelite.http.api.RuneLiteAPI;

/**
 * Plans a recording again offline the way the plugin planned it live: the core clue resolved with today's step data,
 * the stages left, the needs, the plan and the guide's sub-steps, every client read answered from the recording's tape.
 */
public final class CampaignReplay
{
	private static final String ITEM_DEFINITION = "getItemDefinition";
	/** The client reads a lenient replay answers from its snapshot: an item's name, a varbit, a varp, a real level. */
	private static final Pattern SNAPSHOT_READ =
		Pattern.compile("(getItemDefinition|getVarbitValue|getVarpValue|getRealSkillLevel)\\((\\w+)\\)(\\.getName\\(\\))?");

	private final WalkTable table;
	private final WorldMap map;
	private final Catalog catalog;
	private final NoTeleportAreas noTeleport;
	private final RuneModel runes;
	private final StepIndex index;
	private Map<String, String> sourcesByKey;

	private CampaignReplay(WalkTable table, WorldMap map, Catalog catalog, NoTeleportAreas noTeleport, RuneModel runes, StepIndex index)
	{
		this.table = table;
		this.map = map;
		this.catalog = catalog;
		this.noTeleport = noTeleport;
		this.runes = runes;
		this.index = index;
	}

	/** The bundled walk table and world map, catalog and step data, and the rune model slice the tests plan with. */
	public static CampaignReplay load() throws IOException
	{
		return new CampaignReplay(WalkTable.load(RuneLiteAPI.GSON), WorldMap.load(), Catalog.read(RuneLiteAPI.GSON), NoTeleportAreas.load(), Loadouts.runeModel(),
			StepIndex.read(new Gson()));
	}

	/**
	 * A replay that throws (a read that isn't on the tape, core lost the clue) comes back as an outcome saying so, which
	 * the golden test reports apart from route changes.
	 *
	 * @param folder where the recording's scene file is
	 */
	Outcome replay(CampaignRecording recording, Path folder) throws IOException
	{
		try
		{
			return plan(recording, folder);
		}
		catch (RuntimeException e)
		{
			return Outcome.failed(e);
		}
	}

	private Outcome plan(CampaignRecording recording, Path folder) throws IOException
	{
		Guide guide = guide(recording, folder, Variant.asRecorded(recording));
		return Outcome.of(guide.input, guide.plan, guide.subSteps);
	}

	/** Every finished step whose replayed guide has a sub-step {@code kept}, with the step and needs it was written for. */
	public static List<Guide> guides(Predicate<SubStep> kept) throws IOException
	{
		List<Guide> guides = new ArrayList<>();
		eachGuide(guide ->
		{
			if (guide.subSteps.stream().anyMatch(kept))
			{
				guides.add(guide.withInput(null).withLister(null));
			}
		});
		return guides;
	}

	/** Every item name the recordings were given, by id. */
	public static Map<Integer, String> itemNames() throws IOException
	{
		return Goldens.openForTest().itemNames();
	}

	/** Every finished step's replayed guide in turn, whole: one at a time, as each start's walk is large. */
	public static void eachGuide(Consumer<Guide> visitor) throws IOException
	{
		CampaignReplay replay = load();
		Goldens goldens = Goldens.openForTest();
		for (Path file : goldens.files())
		{
			CampaignRecording recording = goldens.read(file);
			visitor.accept(replay.guide(recording, file.getParent(), Variant.asRecorded(recording)));
		}
	}

	@Value
	public static class Guide
	{
		String key;
		Step step;
		StepNeeds needs;
		PlayerSnapshot player;
		/** The item names the client gave while the step was recorded, by id. */
		Map<Integer, String> names;
		/** What the plan was planned from; null in {@link #guides}, which keeps many and its start's walk is large. */
		@With
		PlanInput input;
		Plan plan;
		List<SubStep> subSteps;
		/** Lists the sub-steps of a route for the step, reading the recording's tape; null in {@link #guides}. */
		@With
		SubSteps lister;
		/** The STASH units whose items a walk of the guide took out, as the client's unit memory records them. */
		Set<Integer> emptiedStashes;
	}

	/**
	 * Whom a replay plans for: the recording's own account, bank and settings, or another over the same step and tape.
	 * Another one owns what the tape never named, so it replays leniently: a read the tape lacks is answered from its
	 * snapshot and the names table, and a STASH unit, gear bonus or banked kit that was not recorded gets a default.
	 */
	@Value
	@Builder(toBuilder = true)
	static class Variant
	{
		PlayerSnapshot player;
		PlayerSnapshot banked;
		PlannerSettings settings;
		/** Every item name the recordings know; null for a strict replay of the recording as it was. */
		Map<Integer, String> names;
		/** Another account's built and filled STASH tiers, which replace the recorded units' states; null to keep those. */
		Set<String> filledStashTiers;

		static Variant asRecorded(CampaignRecording recording)
		{
			return builder().player(recording.player).banked(recording.banked).settings(PlanReplay.recorded(recording.settings)).build();
		}

		boolean isLenient()
		{
			return names != null;
		}
	}

	/** The guide a recording's step gets for {@code variant}, which fails on a read the tape lacks only when strict. */
	Guide guide(CampaignRecording recording, Path folder, Variant variant) throws IOException
	{
		PlayerSnapshot player = variant.getPlayer();
		PlayerSnapshot banked = variant.getBanked();
		Client client = (variant.isLenient() ? ClientTape.replaying(recording.client, key -> fromSnapshot(key, player, variant.getNames()))
			: ClientTape.replaying(recording.client)).client();
		Step travel = StageTarget.travelStep(asLive(resolve(recording, client), player, banked), StageTarget.owned(player, banked));
		Set<Integer> emptiedStashes = new HashSet<>();
		StepNeeds needs = new StepNeeds(client,
			id -> emptiedStashes.contains(id) ? StashMemory.State.EMPTY : stashState(recording, id, variant),
			(bonus, owned) -> gearPieces(recording, bonus.name(), owned, variant), () -> StepNeeds.ownedItemIds(player, banked),
			player::finished, () -> new WorldPoint(recording.startTile[0], recording.startTile[1], recording.startTile[2]));
		AvailabilityEngine engine = new AvailabilityEngine(runes,
			id -> variant.isLenient() ? variant.getNames().getOrDefault(id, "item " + id) : recordedName(recording, id));
		PlanStart start = start(recording, folder, engine, player);
		PlanInput input = PlanInput.builder()
			.step(travel)
			.player(player)
			.banked(banked)
			.pinPending(recording.pinPending)
			.atOpenBank(recording.atOpenBank)
			.required(needs.of(travel))
			.engine(engine)
			.nowMinutes(recording.nowMinutes)
			.catalog(catalog)
			.table(table)
			.noTeleport(noTeleport)
			.start(start)
			.settings(variant.getSettings())
			.revertTicksLeft(recording.revertTicksLeft)
			.refusedChanges(recording.refusedChanges)
			.foreignHouseStart(recording.foreignHouseStart)
			.build();
		Plan plan = Planner.plan(input);
		SubSteps subSteps = new SubSteps(client, () -> player, id -> onlyInBankedKit(recording, id, variant), needs, () -> start,
			(carrier, depth) -> variant.isLenient() ? null : recording.risk, id -> false, catalog::getTeleports, id -> null, runes::staves);
		List<SubStep> guide = plan.getBest() == null ? List.of() : subSteps.of(plan.getBest(), travel);
		return new Guide(recording.key, travel, needs, player, recordedNames(recording), input, plan, guide, subSteps, emptiedStashes);
	}

	private static Map<Integer, String> recordedNames(CampaignRecording recording)
	{
		Pattern read = Pattern.compile("getItemDefinition\\((\\d+)\\)\\.getName\\(\\)");
		Map<Integer, String> names = new HashMap<>();
		recording.client.forEach((call, value) ->
		{
			Matcher name = read.matcher(call);
			if (name.matches() && value != null)
			{
				names.put(Integer.parseInt(name.group(1)), value.toString());
			}
		});
		return names;
	}

	/** A recording without taped NPC shows resolves with every NPC shown. */
	private static boolean shownOnTape(Client client, int npcId)
	{
		try
		{
			return StepResolver.isShown(client, npcId);
		}
		catch (IllegalStateException notOnTape)
		{
			return true;
		}
	}

	private Step resolve(CampaignRecording recording, Client client)
	{
		try
		{
			StepResolver resolver = new StepResolver(() -> index, id -> shownOnTape(client, id));
			Step step = resolveAsRecorded(resolver, CoreClues.entry(recording.coreClue), recording.challengeCompleted, client);
			if (step.getKey().equals(recording.key))
			{
				return step;
			}
			String moved = sourceOf(recording.key);
			if (moved == null)
			{
				throw new IllegalStateException("core has no clue with key " + recording.key + " any more");
			}
			return resolver.resolve(CoreClues.entry(moved), CoreClues.plugin(client));
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("can't read core's clue " + recording.coreClue + " for " + recording.key, e);
		}
	}

	/**
	 * Core's clues are shared objects: replayed in the live client on Finish, a Sherlock task done since the capture is
	 * done on the very clue the replay reads, so it is set back to its captured state for the resolve.
	 */
	private Step resolveAsRecorded(StepResolver resolver, ClueScroll clue, Boolean completed, Client client)
		throws ReflectiveOperationException
	{
		if (!(clue instanceof SkillChallengeClue) || completed == null)
		{
			return resolver.resolve(clue, CoreClues.plugin(client));
		}
		SkillChallengeClue challenge = (SkillChallengeClue) clue;
		boolean live = challenge.isChallengeCompleted();
		challenge.setChallengeCompleted(completed);
		try
		{
			return resolver.resolve(clue, CoreClues.plugin(client));
		}
		finally
		{
			challenge.setChallengeCompleted(live);
		}
	}

	/** Core's lists moved (a RuneLite update): each clue's place found again by its key, read with every var at 0. */
	private String sourceOf(String key) throws ReflectiveOperationException
	{
		if (sourcesByKey == null)
		{
			sourcesByKey = new HashMap<>();
			StepResolver resolver = new StepResolver(() -> index);
			for (Map.Entry<String, ClueScroll> clue : CoreClues.steps().entrySet())
			{
				sourcesByKey.putIfAbsent(resolver.resolve(clue.getValue(), CoreClues.plugin()).getKey(), clue.getKey());
			}
		}
		return sourcesByKey.get(key);
	}

	private PlanStart start(CampaignRecording recording, Path folder, AvailabilityEngine engine, PlayerSnapshot player) throws IOException
	{
		WorldPoint tile = new WorldPoint(recording.startTile[0], recording.startTile[1], recording.startTile[2]);
		boolean[] rowOpen = new WalkGates(table, player, engine, recording.nowMinutes).rowOpen();
		LoadedScene scene = recording.sceneFile == null ? null : scene(folder.resolve(recording.sceneFile));
		WalkCosts walk = WalkCosts.from(Ground.world(map, scene, table, row -> rowOpen[row]), tile);
		switch (PlanStart.Kind.valueOf(recording.startKind))
		{
			case SCENE:
				return PlanStart.scene(tile, walk);
			case AT_NODE:
				return PlanStart.atNode(table, table.node(tile));
			default:
				return PlanStart.teleportOnly(tile, walk);
		}
	}

	/** The recorder tapes the names of the items the live notes listed. */
	private static String recordedName(CampaignRecording recording, int itemId)
	{
		Object name = recording.client.get("getItemDefinition(" + itemId + ").getName()");
		return name != null ? name.toString() : "item " + itemId;
	}

	/** The step as the live client hands it on: a kill for a key the player owns, carried or banked, is dropped. */
	static Step asLive(Step resolved, PlayerSnapshot player, PlayerSnapshot banked)
	{
		return Stages.adjusted(resolved, id -> owns(player, banked, id), player.getPosition().getTile());
	}

	private static boolean owns(PlayerSnapshot player, PlayerSnapshot banked, int itemId)
	{
		return player.getInventory().containsKey(itemId) || player.getWorn().containsKey(itemId)
			|| banked != null && (banked.getBank().containsKey(itemId) || banked.getGroupStorage().containsKey(itemId));
	}

	private static LoadedScene scene(Path file) throws IOException
	{
		try (InputStream in = Files.newInputStream(file))
		{
			return SceneFiles.read(in).getScene();
		}
	}

	/** The tape form of what a lenient replay's snapshot says for a read the tape lacks, or null when it can't say. */
	private static Object fromSnapshot(String key, PlayerSnapshot player, Map<Integer, String> names)
	{
		Matcher read = SNAPSHOT_READ.matcher(key);
		if (!read.matches() || read.group(1).equals(ITEM_DEFINITION) != (read.group(3) != null))
		{
			return null;
		}
		switch (read.group(1))
		{
			case ITEM_DEFINITION:
				return names.getOrDefault(Integer.parseInt(read.group(2)), "item " + read.group(2));
			case "getVarbitValue":
				return player.getVarbits().getOrDefault(Integer.parseInt(read.group(2)), 0);
			case "getVarpValue":
				return player.getVarps().getOrDefault(Integer.parseInt(read.group(2)), 0);
			default:
				return player.getRealLevels().getOrDefault(Skill.valueOf(read.group(2)), 1);
		}
	}

	private static StashMemory.State stashState(CampaignRecording recording, int objectId, Variant variant)
	{
		if (variant.getFilledStashTiers() != null)
		{
			return variant.getFilledStashTiers().contains(recording.tier) ? StashMemory.State.FILLED : StashMemory.State.NOT_BUILT;
		}
		String state = recording.stashStates.get(objectId);
		if (state == null && variant.isLenient())
		{
			return StashMemory.State.NOT_BUILT;
		}
		if (state == null)
		{
			throw new IllegalStateException("STASH unit " + objectId + " was not recorded");
		}
		return StashMemory.State.valueOf(state);
	}

	private static Map<Integer, GearPicker.Piece> gearPieces(CampaignRecording recording, String bonus, Collection<Integer> owned,
		Variant variant)
	{
		Map<Integer, GearPicker.Piece> pieces = recording.gearPieces.get(bonus);
		if (pieces == null && variant.isLenient())
		{
			return Map.of();
		}
		if (pieces == null)
		{
			throw new IllegalStateException("gear bonus " + bonus + " was not recorded");
		}
		return pieces.entrySet().stream().filter(piece -> owned.contains(piece.getKey()))
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

	private static boolean onlyInBankedKit(CampaignRecording recording, int itemId, Variant variant)
	{
		Boolean only = recording.onlyInBankedKit.get(itemId);
		if (only == null && variant.isLenient())
		{
			return false;
		}
		if (only == null)
		{
			throw new IllegalStateException("whether item " + itemId + " is only in the banked kit was not recorded");
		}
		return only;
	}
}
