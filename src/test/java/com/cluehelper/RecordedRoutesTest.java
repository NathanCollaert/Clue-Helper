package com.cluehelper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

import com.cluehelper.player.Loadouts;
import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.route.DriftSteps;
import com.cluehelper.route.Ground;
import com.cluehelper.route.NoTeleportAreas;
import com.cluehelper.route.Plan;
import com.cluehelper.route.PlanInput;
import com.cluehelper.route.PlanRecording;
import com.cluehelper.route.PlanStart;
import com.cluehelper.route.Planner;
import com.cluehelper.route.PlannerSettings;
import com.cluehelper.route.RequiredItems;
import com.cluehelper.route.RouteCheck;
import com.cluehelper.route.RouteText;
import com.cluehelper.route.WalkCosts;
import com.cluehelper.route.WalkGates;
import com.cluehelper.route.WalkTable;
import com.cluehelper.route.WorldMap;
import com.cluehelper.step.Step;
import com.cluehelper.transport.AvailabilityEngine;
import com.cluehelper.transport.Catalog;
import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.plugins.cluescrolls.clues.item.ItemRequirements;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

/**
 * Plans recorded in the client, planned again: the inputs a hand-built case would miss. Each recording or pasted route
 * report in Clue-Helper-Recordings' {@code plans} folder is a case, its name saying what it pins, with its signed-off
 * route in {@code plans/expected.txt}: adding a case is adding its file and its line. Each route must also be sound,
 * and the same when planned twice.
 */
public class RecordedRoutesTest
{
	private static final Path PLANS = Siblings.RECORDINGS.resolve("plans");
	private static final Path EXPECTED = PLANS.resolve("expected.txt");
	private static final Path ACTUAL = Paths.get("build/plans-expected.txt");

	@Test
	public void recordedPlansReplayTheirSignedOffRoute() throws IOException
	{
		assumeTrue(PLANS + " is missing: clone Clue-Helper-Recordings beside the plugin to replay its plans", Files.isDirectory(PLANS));
		Golden.assertMatches("recorded plans' routes", Files.readAllLines(EXPECTED, StandardCharsets.UTF_8), routes(), ACTUAL,
			"once the new route is the right one, copy " + ACTUAL + " over " + EXPECTED);
	}

	/** Each case's file name and its route, which must be sound and the same when planned twice. */
	private static List<String> routes() throws IOException
	{
		List<String> routes = new ArrayList<>();
		PlanReplay replay = new PlanReplay();
		try (Stream<Path> files = Files.list(PLANS))
		{
			for (Path file : files.filter(RecordedRoutesTest::isCase).sorted().collect(Collectors.toList()))
			{
				PlanRecording recording = new Gson().fromJson(PlanReplay.recordingJson(file.toFile()), PlanRecording.class);
				PlanInput input = replay.input(recording, PlanReplay.sceneBeside(file.toFile()));
				Plan plan = Planner.plan(input);
				RouteCheck.assertSound(input, plan);
				String route = RouteText.describe(input, plan.getBest());
				assertEquals(file.getFileName() + " planned twice", route, RouteText.describe(input, Planner.plan(input).getBest()));
				routes.add(file.getFileName() + "\t" + route);
			}
		}
		return routes;
	}

	private static boolean isCase(Path file)
	{
		String name = file.getFileName().toString();
		return !file.equals(EXPECTED) && (name.endsWith(".json") || name.endsWith(PlanReplay.REPORT));
	}

	/** A player's route report must replay to the route they saw, or a reported bug can't be reproduced. */
	@Test
	public void aRecordedPlanReplaysTheSameRoute() throws IOException
	{
		String[][] cases = {
			{"maxed-main", "coordinate:3548", "3164 3486 0"},
			{"mid-ironman", "map:3599", "3222 3218 0"},
			{"hcim", "coordinate:3556", "2965 3380 0"},
			{"uim", "cryptic:probably filled with wizards socks.", "3093 3244 0"},
			{"f2p", "spot:MISTHALIN_VARROCK_STONE_CIRCLE", "3012 3355 0"},
		};
		long now = 29_000_000L;
		PlanReplay replay = new PlanReplay();
		Map<String, Step> steps = DriftSteps.read();
		WalkTable table = WalkTable.load(RuneLiteAPI.GSON);
		WorldMap map = WorldMap.load();
		Catalog catalog = Catalog.read(RuneLiteAPI.GSON);
		AvailabilityEngine engine = new AvailabilityEngine(Loadouts.runeModel(), id -> "item " + id);
		RequiredItems spade = RequiredItems.builder()
			.needs(List.of(new RequiredItems.Need("spade", ItemRequirements.item(ItemID.SPADE), false))).build();
		List<String> failures = new ArrayList<>();
		for (String[] c : cases)
		{
			Loadouts.Loadout loadout = Loadouts.load(c[0]);
			String[] xyz = c[2].split(" ");
			WorldPoint tile = new WorldPoint(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]));
			PlayerSnapshot player = Loadouts.withSpade(loadout.getCarried());
			boolean[] rowOpen = new WalkGates(table, player, engine, now).rowOpen();
			PlanInput live = PlanInput.builder().step(steps.get(c[1])).player(player).banked(loadout.getBankedSnapshot())
				.required(spade).engine(engine).nowMinutes(now).catalog(catalog).table(table).noTeleport(NoTeleportAreas.load())
				.start(PlanStart.teleportOnly(tile, WalkCosts.from(Ground.world(map, null, table, row -> rowOpen[row]), tile)))
				.settings(PlannerSettings.builder().build()).build();
			Plan plan = Planner.plan(live);
			String json = RuneLiteAPI.GSON.toJson(PlanRecording.forReport(plan, live));
			PlanInput replayedInput = replay.input(new Gson().fromJson(json, PlanRecording.class), null);
			String replayed = RouteText.describe(replayedInput, Planner.plan(replayedInput).getBest());
			String planned = RouteText.describe(live, plan.getBest());
			if (plan.getBest() == null || !planned.equals(replayed))
			{
				failures.add(c[0] + " " + c[1] + ": planned " + planned + ", replayed " + replayed);
			}
		}
		assertEquals("", String.join("\n", failures));
	}
}
