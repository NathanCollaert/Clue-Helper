package com.cluehelper.route;

import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.step.*;
import com.cluehelper.transport.LevelNeed;
import java.util.*;
import lombok.Getter;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import static java.util.stream.Collectors.*;

/**
 * One plan with everything it was planned from, as JSON: what a route report carries, and what the developer tools plan
 * again offline.
 */
@Getter
public final class PlanRecording
{
	/** Raised when a field changes meaning, so an older reader refuses the block rather than misreading it. */
	public static final int FORMAT = 1;
	private static final long NANOS_PER_MILLI = 1_000_000;
	/** No route or need spends more of an item: a larger count would only tell how rich the player is. */
	private static final int MOST_COUNTED = 10_000;

	int format;
	String stepKey;
	String stepType;
	String tier;
	String kind;
	List<int[]> targets;
	List<RecordedStage> stages;
	PlayerSnapshot player;
	PlayerSnapshot banked;
	boolean pinPending;
	boolean atOpenBank;
	long nowMinutes;
	String startKind;
	int[] startTile;
	PlannerSettings settings;
	int revertTicksLeft;
	Set<String> refusedChanges;
	boolean foreignHouseStart;
	String followedFirstTransport;
	String followedIdentity;
	String stash;
	List<RecordedNeed> needs;
	long liveMillis;
	int liveLabels;

	private PlanRecording()
	{
	}

	public static PlanRecording of(Plan plan, PlanInput input)
	{
		Step step = input.getStep();
		PlanRecording r = new PlanRecording();
		r.format = FORMAT;
		r.stepKey = step.getKey();
		r.stepType = step.getType();
		r.tier = step.getTier();
		r.kind = step.getKind().name();
		r.targets = step.getTargets().stream().map(PlanRecording::xyz).collect(toList());
		r.stages = step.getStages().stream().map(RecordedStage::of).collect(toList());
		r.player = input.getPlayer();
		r.banked = input.getBanked();
		r.pinPending = input.isPinPending();
		r.atOpenBank = input.isAtOpenBank();
		r.nowMinutes = input.getNowMinutes();
		r.startKind = input.getStart().getKind().name();
		r.startTile = xyz(input.getStart().getTile());
		r.settings = input.getSettings();
		r.revertTicksLeft = input.getRevertTicksLeft();
		r.refusedChanges = input.getRefusedChanges();
		r.foreignHouseStart = input.isForeignHouseStart();
		r.followedFirstTransport = input.getFollowedFirstTransport();
		r.followedIdentity = input.getFollowedIdentity();
		r.stash = input.getRequired().getStash().name();
		r.needs = needs(input);
		r.liveMillis = plan.getSearchNanos() / NANOS_PER_MILLI;
		r.liveLabels = plan.getLabels();
		return r;
	}

	/**
	 * For a route report, which a player posts in public, told only what no plan tells apart: the bank holds only the
	 * items a route could use, counts stop at {@link #MOST_COUNTED}, and each level is snapped down to the nearest one
	 * the data tests, so the levels can't be looked up on the hiscores.
	 */
	public static PlanRecording forReport(Plan plan, PlanInput input)
	{
		Set<Integer> usable = UsableItems.of(input, input.getEngine().getRunes(), input.getRequired(), input.getStep());
		Map<String, List<Integer>> levelSteps = input.getCatalog().getLevelSteps();
		PlanInput cut = input.toBuilder()
			.player(reduced(UsableItems.cutDown(input.getPlayer(), usable), levelSteps))
			.banked(reduced(UsableItems.cutDown(input.getBanked(), usable), levelSteps))
			.build();
		return of(plan, cut);
	}

	private static PlayerSnapshot reduced(PlayerSnapshot snapshot, Map<String, List<Integer>> levelSteps)
	{
		if (snapshot == null)
		{
			return null;
		}
		return snapshot.toBuilder()
			.inventory(capped(snapshot.getInventory()))
			.worn(capped(snapshot.getWorn()))
			.pouch(capped(snapshot.getPouch()))
			.bank(capped(snapshot.getBank()))
			.groupStorage(capped(snapshot.getGroupStorage()))
			.realLevels(snapped(snapshot.getRealLevels(), levelSteps))
			.boostedLevels(snapped(snapshot.getBoostedLevels(), levelSteps))
			.totalLevel(snapped(levelSteps.get(LevelNeed.Aggregate.TOTAL.name()), snapshot.getTotalLevel()))
			.combatLevel(snapped(levelSteps.get(LevelNeed.Aggregate.COMBAT.name()), snapshot.getCombatLevel()))
			.build();
	}

	private static Map<Integer, Integer> capped(Map<Integer, Integer> counts)
	{
		return counts.entrySet().stream().collect(toMap(Map.Entry::getKey, count -> Math.min(count.getValue(), MOST_COUNTED)));
	}

	private static Map<Skill, Integer> snapped(Map<Skill, Integer> levels, Map<String, List<Integer>> levelSteps)
	{
		Map<Skill, Integer> snapped = new EnumMap<>(Skill.class);
		levels.forEach((skill, level) -> snapped.put(skill, snapped(levelSteps.get(skill.name()), level)));
		return snapped;
	}

	/** The highest of {@code steps} at or below {@code level}; 1 when none is. */
	private static int snapped(List<Integer> steps, int level)
	{
		return steps == null ? 1 : steps.stream().filter(step -> step <= level).max(Integer::compare).orElse(1);
	}

	/** A need as the owned items that count for it: its "all of" sets are kept as "any of". */
	private static List<RecordedNeed> needs(PlanInput input)
	{
		Set<Integer> owned = StepNeeds.ownedItemIds(input.getPlayer(), input.getBanked());
		return input.getRequired().getNeeds().stream().map(need -> RecordedNeed.of(need, owned)).collect(toList());
	}

	private static int[] xyz(WorldPoint tile)
	{
		return tile == null ? null : new int[]{tile.getX(), tile.getY(), tile.getPlane()};
	}

	@Getter
	public static final class RecordedStage
	{
		String kind;
		String act;
		List<int[]> tiles;
		List<String> worn;

		private RecordedStage()
		{
		}

		private static RecordedStage of(Stage stage)
		{
			RecordedStage recorded = new RecordedStage();
			recorded.kind = stage.getKind().name();
			recorded.act = stage.getAct();
			recorded.tiles = stage.getTiles().stream().map(PlanRecording::xyz).collect(toList());
			recorded.worn = stage.getWorn();
			return recorded;
		}
	}

	@Getter
	public static final class RecordedNeed
	{
		String name;
		boolean stepItem;
		List<Integer> ids;
		/** Gear needs only: the bonus total and each owned piece. */
		int gearAtLeast;
		List<GearPicker.Piece> gearPieces;

		private RecordedNeed()
		{
		}

		private static RecordedNeed of(RequiredItems.Need need, Set<Integer> owned)
		{
			RecordedNeed recorded = new RecordedNeed();
			recorded.name = need.getName();
			recorded.stepItem = need.isStepItem();
			recorded.ids = owned.stream().filter(need.getRequirement()::fulfilledBy).sorted().collect(toList());
			if (need.getRequirement() instanceof GearRequirement)
			{
				GearRequirement gear = (GearRequirement) need.getRequirement();
				recorded.gearAtLeast = gear.getAtLeast();
				recorded.gearPieces = List.copyOf(gear.getPieces().values());
			}
			return recorded;
		}
	}
}
