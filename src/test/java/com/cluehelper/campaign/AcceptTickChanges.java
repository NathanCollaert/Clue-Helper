package com.cluehelper.campaign;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Takes the new tick counts of the steps the last golden test marked {@code ticks}, and nothing else: a step whose
 * route or guide changed is refused, it needs playing again. Run after reading changed.html: gradlew acceptTickChanges.
 * A step whose outcome is no longer the one the report showed is refused too: run the tests and read it again.
 *
 * <p>A best route whose ticks moved by more than half (and more than {@link #SMALL_TICK_CHANGE}) is refused unless
 * {@code -PlargeTicks} is given: a jump like 20 to 200 is more likely a lost teleport than a retimed one.
 *
 * <p>With {@code -Pwording} it also takes the steps whose route, sub-steps, kinds and targets are the same and whose
 * guide lines only read differently: a sub-step reworded on purpose, which playing again would show nothing new about.
 *
 * <p>With {@code -Ptargets} it takes the steps where only what a line outlines or clicks changed.
 *
 * <p>With {@code -Proutes} it takes route changes too, read in changed.html as right from the recorded start: a planner
 * change shows there already, and playing the step again would record it from wherever the player stands instead.
 *
 * <p>Each step taken leaves {@code changed.txt}, so the campaign doesn't put it back in its queue.
 */
public final class AcceptTickChanges
{
	private static final String WORDING = "wording";
	private static final String TARGETS = "targets";
	private static final String LARGE_TICKS = "largeTicks";
	private static final String ROUTES = "routes";
	private static final int SMALL_TICK_CHANGE = 10;

	private AcceptTickChanges()
	{
	}

	public static void main(String[] args) throws IOException
	{
		if (!Files.exists(CampaignFiles.CHANGED))
		{
			System.out.println("No " + CampaignFiles.CHANGED + ": run the tests first");
			return;
		}
		List<String> options = List.of(args);
		CampaignReplay replay = CampaignReplay.load();
		Goldens goldens = Goldens.open();
		List<String> left = new ArrayList<>();
		List<String> changed = Files.readAllLines(CampaignFiles.CHANGED, StandardCharsets.UTF_8);
		for (String line : changed)
		{
			String[] parts = line.split("	");
			if (parts.length != 4 || !accept(replay, goldens, parts, options))
			{
				left.add(line);
			}
		}
		Files.write(CampaignFiles.CHANGED, left, StandardCharsets.UTF_8);
		System.out.println(changed.size() - left.size() + " changes accepted" + (options.isEmpty() ? "" : ", with " + options));
	}

	/** @param reported the kind, key, file and fingerprint of the outcome the report showed */
	private static boolean accept(CampaignReplay replay, Goldens goldens, String[] reported, List<String> options) throws IOException
	{
		CampaignRecording recording = goldens.read(Paths.get(reported[2]));
		Outcome now = replay.replay(recording, Paths.get(reported[2]).getParent());
		String refusal = refusal(recording.expected, now, reported[3], options);
		if (refusal != null)
		{
			System.out.println("refused " + recording.key + ": " + refusal);
			return false;
		}
		System.out.println(recording.key + "\n  was " + bestLine(recording.expected) + "\n  now " + bestLine(now));
		goldens.accept(recording, now);
		return true;
	}

	/** Why {@code now} may not replace {@code expected} with these options, or null when it may. */
	private static String refusal(Outcome expected, Outcome now, String reportedFingerprint, List<String> options)
	{
		if (!now.fingerprint().equals(reportedFingerprint))
		{
			return "it replays differently from the report that was read: run the tests and read changed.html again";
		}
		Outcome.Change change = expected.changeTo(now);
		boolean taken = change == Outcome.Change.TICKS
			|| options.contains(WORDING) && change == Outcome.Change.ROUTE && expected.isRewordingOf(now)
			|| options.contains(TARGETS) && change == Outcome.Change.TARGETS
			|| options.contains(ROUTES) && (change == Outcome.Change.ROUTE || change == Outcome.Change.TARGETS);
		if (!taken)
		{
			return change + " now, play it again in the campaign";
		}
		if (!options.contains(LARGE_TICKS) && isLargeTickChange(expected.bestTicks(), now.bestTicks()))
		{
			return "best route " + expected.bestTicks() + "t → " + now.bestTicks() + "t; read it, then -PlargeTicks";
		}
		return null;
	}

	private static boolean isLargeTickChange(int before, int after)
	{
		int moved = Math.abs(after - before);
		return before >= 0 && after >= 0 && moved > SMALL_TICK_CHANGE && moved * 2 > before;
	}

	private static String bestLine(Outcome outcome)
	{
		List<String> route = outcome.getRoute();
		return route.isEmpty() ? "" : route.get(0);
	}
}
