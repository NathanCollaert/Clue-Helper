package com.cluehelper.campaign;

import com.cluehelper.guide.SubSteps;
import com.cluehelper.memory.BankMemory;
import com.cluehelper.memory.StashMemory;
import com.cluehelper.player.RuneModel;
import com.cluehelper.route.GearPicker;
import com.cluehelper.route.GearPieces;
import com.cluehelper.route.LoadedScene;
import com.cluehelper.route.Plan;
import com.cluehelper.route.PlanInput;
import com.cluehelper.route.RequiredItems;
import com.cluehelper.route.StageTarget;
import com.cluehelper.route.StepNeeds;
import com.cluehelper.route.UsableItems;
import com.cluehelper.route.WalkCosts;
import com.cluehelper.route.WildernessRisk;
import com.cluehelper.step.CoreClues;
import com.cluehelper.step.Step;
import com.cluehelper.step.StepIndex;
import com.cluehelper.step.StepResolver;
import com.cluehelper.step.SubStep;
import com.cluehelper.transport.CatalogRow;
import com.cluehelper.transport.ItemClause;
import com.cluehelper.transport.Requirements;
import com.google.gson.Gson;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Stream;
import lombok.Value;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;
import net.runelite.client.plugins.cluescrolls.clues.SkillChallengeClue;

/**
 * Client thread. Turns a step's first live plan into a recording: the clue resolved, its needs judged and its guide
 * written again through a {@link ClientTape}, so every client read lands on the tape, and the snapshots cut down to the
 * items the planner could use. The outcome kept is the live plan's route with the guide those same inputs give.
 */
public final class CampaignRecorder
{
	private final Client client;
	private final StashMemory stash;
	private final GearPieces gearPieces;
	private final BankMemory bankMemory;
	private final Supplier<RuneModel> runes;
	private final WildernessRisk risk;
	private final StepIndex index = StepIndex.read(new Gson());

	/** @param runes the player model's, loaded from the client's cache after start */
	public CampaignRecorder(Client client, StashMemory stash, GearPieces gearPieces, BankMemory bankMemory, Supplier<RuneModel> runes,
		WildernessRisk risk)
	{
		this.risk = risk;
		this.client = client;
		this.stash = stash;
		this.gearPieces = gearPieces;
		this.bankMemory = bankMemory;
		this.runes = runes;
	}

	/** What Finish saves and Bug reports; {@link #problems} say why a replay can't give it back. */
	@Value
	static class Capture
	{
		CampaignRecording recording;
		LoadedScene scene;
		WorldPoint sceneTile;
		List<String> problems;
	}

	/** @param coreClue the mocked clue's place in core's lists */
	Capture capture(String coreClue, Plan plan, PlanInput input) throws ReflectiveOperationException
	{
		CampaignRecording recording = new CampaignRecording();
		ClientTape tape = ClientTape.recording(client);
		ClueScroll clue = CoreClues.entry(coreClue);
		Step step = new StepResolver(() -> index, id -> StepResolver.isShown(tape.client(), id)).resolve(clue, CoreClues.plugin(tape.client()));
		Step travel = StageTarget.travelStep(CampaignReplay.asLive(step, input.getPlayer(), input.getBanked()),
			StageTarget.owned(input.getPlayer(), input.getBanked()));
		recording.stashStates = new TreeMap<>();
		recording.gearPieces = new TreeMap<>();
		recording.onlyInBankedKit = new TreeMap<>();
		StepNeeds needs = new StepNeeds(tape.client(), id -> recordStash(recording, id),
			(bonus, owned) -> recordGear(recording, bonus.name(), gearPieces.of(bonus, owned)),
			() -> StepNeeds.ownedItemIds(input.getPlayer(), input.getBanked()), input.getPlayer()::finished,
			() -> input.getStart() == null ? null : input.getStart().getTile());
		RequiredItems required = needs.of(travel);
		SubSteps subSteps = new SubSteps(tape.client(), input::getPlayer, id -> recordKit(recording, id), needs, input::getStart,
			(carrier, depth) -> recording.risk = risk.atRisk(carrier, depth), id -> false,
			() -> input.getCatalog() == null ? List.of() : input.getCatalog().getTeleports(), id -> null, input.getEngine().getRunes()::staves);
		List<SubStep> guide = plan.getBest() == null ? List.of() : subSteps.of(plan.getBest(), travel);
		// A replay that plans another route asks about other items: every owned one is on the recording
		StepNeeds.ownedItemIds(input.getPlayer(), input.getBanked()).forEach(id ->
		{
			recordKit(recording, id);
			tape.client().getItemDefinition(id).getName();
		});

		Set<Integer> usable = UsableItems.of(input, runes.get(), required, travel);
		recording.gearPieces.values().forEach(pieces -> usable.addAll(pieces.keySet()));
		recording.key = step.getKey();
		recording.coreClue = coreClue;
		recording.challengeCompleted = clue instanceof SkillChallengeClue ? ((SkillChallengeClue) clue).isChallengeCompleted() : null;
		recording.tier = step.getTier();
		recording.type = step.getType();
		recording.text = step.getText();
		recording.recordedOn = LocalDate.now().toString();
		recording.player = UsableItems.cutDown(input.getPlayer(), usable);
		recording.banked = UsableItems.cutDown(input.getBanked(), usable);
		recording.pinPending = input.isPinPending();
		recording.atOpenBank = input.isAtOpenBank();
		recording.nowMinutes = input.getNowMinutes();
		recording.startKind = input.getStart().getKind().name();
		WorldPoint tile = input.getStart().getTile();
		recording.startTile = new int[]{tile.getX(), tile.getY(), tile.getPlane()};
		recording.settings = input.getSettings();
		recording.revertTicksLeft = input.getRevertTicksLeft();
		recording.refusedChanges = input.getRefusedChanges();
		recording.foreignHouseStart = input.isForeignHouseStart();
		recordNamesInNotes(tape, plan, input);
		recording.client = tape.answers();
		recording.expected = Outcome.of(input, plan, guide);
		WalkCosts walk = input.getStart().getWalk();
		return new Capture(recording, walk == null ? null : walk.getScene(), tile, problems(tape, travel, input.getStep()));
	}

	/**
	 * The engine names the items a no-route note lists (the boat's ecto-tokens, the slope's sled) from its own cache, so
	 * the ones the notes name go on the tape for the replay to name them alike.
	 */
	private void recordNamesInNotes(ClientTape tape, Plan plan, PlanInput input)
	{
		List<String> notes = new ArrayList<>(plan.getRequirementNotes());
		if (plan.getNote() != null)
		{
			notes.add(plan.getNote());
		}
		Stream<Requirements> rows = input.getCatalog() == null ? Stream.empty()
			: input.getCatalog().getTeleports().stream().map(CatalogRow::getRequirements);
		Stream<Requirements> gates = input.getTable() == null ? Stream.empty() : input.getTable().getGates().stream();
		Stream.concat(rows, gates)
			.flatMap(requirements -> requirements.getItems().stream())
			.flatMap(ItemClause::ids)
			.distinct()
			.filter(id -> notes.stream().anyMatch(note -> note.contains(client.getItemDefinition(id).getName())))
			.forEach(id -> tape.client().getItemDefinition(id).getName());
	}

	private static List<String> problems(ClientTape tape, Step travel, Step live)
	{
		List<String> problems = new ArrayList<>();
		tape.unreplayable().forEach(call -> problems.add("a client call a replay can't answer: " + call));
		if (!travel.getKey().equals(live.getKey()) || !travel.getTargets().equals(live.getTargets()))
		{
			problems.add("resolved again, the step differs from the live one: " + travel.getKey() + " " + travel.getTargets()
				+ " vs " + live.getKey() + " " + live.getTargets());
		}
		return List.copyOf(problems);
	}

	private StashMemory.State recordStash(CampaignRecording recording, int objectId)
	{
		StashMemory.State state = stash.state(objectId);
		recording.stashStates.put(objectId, state.name());
		return state;
	}

	private static Map<Integer, GearPicker.Piece> recordGear(CampaignRecording recording, String bonus, Map<Integer, GearPicker.Piece> pieces)
	{
		recording.gearPieces.computeIfAbsent(bonus, b -> new TreeMap<>()).putAll(pieces);
		return pieces;
	}

	private boolean recordKit(CampaignRecording recording, int itemId)
	{
		boolean only = bankMemory.onlyInBankedKit(itemId);
		recording.onlyInBankedKit.put(itemId, only);
		return only;
	}
}
