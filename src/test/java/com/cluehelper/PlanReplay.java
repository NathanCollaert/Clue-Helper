package com.cluehelper;

import com.cluehelper.memory.StashMemory;
import com.cluehelper.player.Loadouts;
import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.route.DriftSteps;
import com.cluehelper.route.GearPicker;
import com.cluehelper.route.GearRequirement;
import com.cluehelper.route.Ground;
import com.cluehelper.route.LoadedScene;
import com.cluehelper.route.NoTeleportAreas;
import com.cluehelper.route.Plan;
import com.cluehelper.route.PlanInput;
import com.cluehelper.route.PlanRecording;
import com.cluehelper.route.PlannerSettings;
import com.cluehelper.route.PlanStart;
import com.cluehelper.route.Planner;
import com.cluehelper.route.RequiredItems;
import com.cluehelper.route.SceneFiles;
import com.cluehelper.route.WalkCosts;
import com.cluehelper.route.WalkGates;
import com.cluehelper.route.WalkTable;
import com.cluehelper.route.WorldMap;
import com.cluehelper.step.Stage;
import com.cluehelper.step.Step;
import com.cluehelper.step.TargetKind;
import com.cluehelper.transport.AvailabilityEngine;
import com.cluehelper.transport.Catalog;
import com.cluehelper.ui.RouteReport;
import com.google.gson.Gson;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import net.runelite.api.Client;
import net.runelite.api.Item;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.plugins.cluescrolls.clues.item.ItemRequirement;
import net.runelite.http.api.RuneLiteAPI;

/**
 * Plans each {@link PlanTrace} recording, and each route report a player pasted into a {@code .txt} file, again, warm
 * and as the live planner does, and prints its time, labels and best route beside the live ones:
 * {@code gradlew planReplay [-Pplans=<folder>]}.
 */
public final class PlanReplay
{
	private static final int WARM_UP = 2;
	private static final int TIMED = 3;
	private static final long NANOS_PER_MILLI = 1_000_000;
	static final String REPORT = ".txt";
	static final String SCENE_SUFFIX = ".scene.gz";

	private final WalkTable table = WalkTable.load(RuneLiteAPI.GSON);
	private final WorldMap map = WorldMap.load();
	private final Catalog catalog = Catalog.read(RuneLiteAPI.GSON);
	private final NoTeleportAreas noTeleport = NoTeleportAreas.load();
	private final Map<String, Step> steps = DriftSteps.read();
	private final AvailabilityEngine engine = new AvailabilityEngine(Loadouts.runeModel(), id -> "item " + id);

	PlanReplay() throws IOException
	{
	}

	public static void main(String[] args) throws IOException
	{
		File folder = new File(args.length > 0 ? args[0] : PlanTrace.PLANS.getPath());
		File[] files = folder.listFiles((dir, name) -> name.endsWith(".json") || name.endsWith(REPORT));
		if (files == null || files.length == 0)
		{
			System.out.println("No recordings in " + folder);
			return;
		}
		Arrays.sort(files);
		PlanReplay replay = new PlanReplay();
		ReportSummary summary = new ReportSummary();
		Gson gson = new Gson();
		for (File file : files)
		{
			PlanRecording recording = gson.fromJson(recordingJson(file), PlanRecording.class);
			PlanInput input = replay.input(recording, sceneBeside(file));
			try
			{
				report(file.getName(), recording, input);
			}
			catch (RuntimeException e)
			{
				// A recording made before a field of the player's state existed reads it as null.
				System.out.println(file.getName() + ": can't replay, " + e);
				continue;
			}
			if (file.getName().endsWith(REPORT))
			{
				System.out.println("  " + Files.readAllLines(file.toPath(), StandardCharsets.UTF_8).stream()
					.filter(line -> line.contains("route report")).findFirst().orElse("no report header").trim());
				summary.lines(input, System.getProperty("faster")).forEach(System.out::println);
			}
		}
	}

	/** The scene {@code PlanTrace} saved beside a recording, or null for a recording without one. */
	static File sceneBeside(File recording)
	{
		File scene = new File(recording.getParentFile(), recording.getName().replaceFirst("\\.json$", SCENE_SUFFIX));
		return recording.getName().endsWith(".json") && scene.isFile() ? scene : null;
	}

	/** What the recording was planned from, with its scene file or null for none. */
	PlanInput input(PlanRecording recording, File scene) throws IOException
	{
		if (recording.getFormat() > PlanRecording.FORMAT)
		{
			throw new IOException("replay data of format " + recording.getFormat() + ": this code reads up to format " + PlanRecording.FORMAT
				+ ", so replay it on a newer checkout");
		}
		return PlanInput.builder()
			.step(step(recording))
			.player(recording.getPlayer())
			.banked(recording.getBanked())
			.pinPending(recording.isPinPending())
			.atOpenBank(recording.isAtOpenBank())
			.required(required(recording))
			.engine(engine)
			.nowMinutes(recording.getNowMinutes())
			.catalog(catalog)
			.table(table)
			.noTeleport(noTeleport)
			.start(start(recording, scene))
			.settings(recorded(recording.getSettings()))
			.revertTicksLeft(recording.getRevertTicksLeft())
			.refusedChanges(recording.getRefusedChanges())
			.foreignHouseStart(recording.isForeignHouseStart())
			.followedFirstTransport(recording.getFollowedFirstTransport())
			.followedIdentity(recording.getFollowedIdentity())
			.build();
	}

	/** The step data's step on the recorded kind and targets, which the client narrows live (a hot/cold dig spot). */
	private Step step(PlanRecording recording)
	{
		Step known = steps.get(recording.getStepKey());
		return known == null ? stepOf(recording)
			: known.toBuilder().kind(TargetKind.valueOf(recording.getKind())).targets(targets(recording)).build();
	}

	static String recordingJson(File file) throws IOException
	{
		String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
		if (!file.getName().endsWith(REPORT))
		{
			return text;
		}
		int start = text.indexOf(RouteReport.REPLAY_START);
		int end = text.indexOf(RouteReport.REPLAY_END);
		if (start < 0 || end < start)
		{
			throw new IOException(file + " has no replay data");
		}
		byte[] gzipped = Base64.getMimeDecoder().decode(text.substring(start + RouteReport.REPLAY_START.length(), end).trim());
		try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(gzipped)))
		{
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static void report(String name, PlanRecording recording, PlanInput input)
	{
		Plan plan = null;
		for (int i = 0; i < WARM_UP; i++)
		{
			plan = Planner.plan(input);
		}
		long best = Long.MAX_VALUE;
		for (int i = 0; i < TIMED; i++)
		{
			long started = System.nanoTime();
			plan = Planner.plan(input);
			best = Math.min(best, System.nanoTime() - started);
		}
		System.out.printf("%s: live %d ms %d labels | replay %d ms %d labels | %s%n", name, recording.getLiveMillis(),
			recording.getLiveLabels(), best / NANOS_PER_MILLI, plan.getLabels(),
			plan.getBest() == null ? "no route" : plan.getBest().describe());
	}

	/** A three-step or other key the step data lacks: its targets are enough to plan. */
	private static Step stepOf(PlanRecording recording)
	{
		List<WorldPoint> targets = targets(recording);
		List<Stage> stages = recording.getStages() == null ? List.of() : recording.getStages().stream().map(PlanReplay::stage).collect(Collectors.toList());
		return Step.builder().key(recording.getStepKey()).type(recording.getStepType()).tier(recording.getTier()).kind(TargetKind.valueOf(recording.getKind()))
			.targets(targets).stages(stages).regions(List.of()).build();
	}

	private static List<WorldPoint> targets(PlanRecording recording)
	{
		return recording.getTargets().stream().map(PlanReplay::point).collect(Collectors.toList());
	}

	private static Stage stage(PlanRecording.RecordedStage recorded)
	{
		return Stage.builder().kind(Stage.Kind.valueOf(recorded.getKind())).act(recorded.getAct())
			.tiles(recorded.getTiles().stream().map(PlanReplay::point).collect(Collectors.toList())).worn(recorded.getWorn()).build();
	}

	private static RequiredItems required(PlanRecording recording)
	{
		List<RequiredItems.Need> needs = recording.getNeeds().stream()
			.map(need -> new RequiredItems.Need(need.getName(), requirement(need), need.isStepItem()))
			.collect(Collectors.toList());
		return RequiredItems.builder().needs(needs).stash(StashMemory.State.valueOf(recording.getStash())).build();
	}

	private static ItemRequirement requirement(PlanRecording.RecordedNeed need)
	{
		if (need.getGearPieces() == null)
		{
			return new AnyOf(Set.copyOf(need.getIds()));
		}
		Map<Integer, GearPicker.Piece> pieces = need.getGearPieces().stream().collect(Collectors.toMap(GearPicker.Piece::getItemId, piece -> piece));
		return new GearRequirement(need.getName(), need.getGearAtLeast(), pieces);
	}

	private PlanStart start(PlanRecording recording, File sceneFile) throws IOException
	{
		WorldPoint tile = point(recording.getStartTile());
		boolean[] rowOpen = new WalkGates(table, recording.getPlayer(), engine, recording.getNowMinutes()).rowOpen();
		LoadedScene scene = sceneFile == null ? null : scene(sceneFile);
		WalkCosts walk = WalkCosts.from(Ground.world(map, scene, table, row -> rowOpen[row]), tile);
		switch (PlanStart.Kind.valueOf(recording.getStartKind()))
		{
			case SCENE:
				return PlanStart.scene(tile, walk);
			case AT_NODE:
				return PlanStart.atNode(table, table.node(tile));
			default:
				return PlanStart.teleportOnly(tile, walk);
		}
	}

	private static LoadedScene scene(File file) throws IOException
	{
		try (InputStream in = new FileInputStream(file))
		{
			return SceneFiles.read(in).getScene();
		}
	}

	private static WorldPoint point(int[] xyz)
	{
		return new WorldPoint(xyz[0], xyz[1], xyz[2]);
	}

	/** Recordings made before the Save consumables setting replay on its default, Flat fee. */
	public static PlannerSettings recorded(PlannerSettings settings)
	{
		return settings.getSaveConsumables() != null ? settings : settings.toBuilder().saveConsumables(SaveConsumables.FLAT_FEE).build();
	}

	/** A recorded need: any one of the owned items that counted for it. */
	private static final class AnyOf implements ItemRequirement
	{
		private final Set<Integer> ids;

		AnyOf(Set<Integer> ids)
		{
			this.ids = ids;
		}

		@Override
		public boolean fulfilledBy(int itemId)
		{
			return ids.contains(itemId);
		}

		@Override
		public boolean fulfilledBy(Item[] items)
		{
			return Arrays.stream(items).anyMatch(item -> ids.contains(item.getId()));
		}

		@Override
		public String getCollectiveName(Client client)
		{
			return "recorded need";
		}
	}
}
