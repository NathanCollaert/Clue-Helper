package com.cluehelper.campaign;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.Test;
import static org.junit.Assert.assertTrue;

/**
 * Every finished campaign step must replay to the outcome the tester signed off. A changed step fails the build: a
 * route or guide change is played again in the campaign, a tick-only one is accepted with {@code acceptTickChanges}
 * after reading {@code build/campaign/changed.html}.
 */
public class CampaignGoldensTest
{
	@Test
	public void finishedStepsReplayTheirSignedOffOutcome() throws IOException
	{
		Goldens goldens = Goldens.openForTest();
		List<Path> files = goldens.files();
		List<ChangeReport.Changed> changed = new ArrayList<>();
		CampaignReplay replay = files.isEmpty() ? null : CampaignReplay.load();
		ReplayProgress progress = new ReplayProgress("campaign replay", files.size());
		int replayed = 0;
		for (Path file : files)
		{
			CampaignRecording recording = goldens.read(file);
			Outcome now = replay.replay(recording, file.getParent());
			progress.done(++replayed);
			Outcome.Change change = recording.expected.changeTo(now);
			if (change != Outcome.Change.NONE)
			{
				changed.add(new ChangeReport.Changed(file, recording, now, change));
			}
		}
		ChangeReport.write(changed);
		System.out.println(files.size() + " campaign steps replayed, " + changed.size() + " changed");
		long failed = changed.stream().filter(step -> step.getChange() == Outcome.Change.FAILED).count();
		assertTrue(changed.size() + " of " + files.size() + " finished steps changed, " + failed + " of them failed to replay (see "
			+ CampaignFiles.CHANGED_PAGE + " for each group and what to do):\n"
			+ changed.stream().map(step -> step.getChange() + " " + step.getRecording().key
				+ (step.getNow().isFailed() ? ": " + step.getNow().getRoute().get(0) : "")).collect(Collectors.joining("\n")),
			changed.isEmpty());
	}
}
