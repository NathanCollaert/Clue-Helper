package com.cluehelper.guide;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Step;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

/** What was played in the client, given to the guide again: at every tick it holds what it held then. */
public class RecordingsReplayTest
{
	private final Map<String, Step> stepByKey = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
		.flatMap(step -> Stream.of(step, step.getAfterwards()))
		.filter(Objects::nonNull)
		.collect(Collectors.toMap(Step::getKey, Function.identity()));

	@Test
	public void theGuideHoldsWhatItHeldWhenItWasPlayed() throws IOException
	{
		assumeTrue("Skipped: no recordings at " + Recording.FOLDER.toAbsolutePath(), Files.isDirectory(Recording.FOLDER));
		StringBuilder differences = new StringBuilder();
		for (Path file : recordings())
		{
			firstDifferenceIn(file).ifPresent(differences::append);
		}
		assertEquals("", differences.toString());
	}

	private static List<Path> recordings() throws IOException
	{
		try (Stream<Path> files = Files.list(Recording.FOLDER))
		{
			return files.filter(file -> file.toString().endsWith(Recording.FILE_ENDING) && !file.toString().endsWith(Recording.MOVES_ENDING)).sorted().collect(Collectors.toList());
		}
	}

	private Optional<String> firstDifferenceIn(Path file) throws IOException
	{
		Guide guide = GuideOutsideTheGame.started();
		Recording.Reader recording = new Recording.Reader();
		int number = 0;
		for (String line : Files.readAllLines(file))
		{
			number++;
			Recording.Tick tick = recording.next(line);
			String held = String.valueOf(tick.getShown());
			String holds = String.valueOf(Recording.shownInJson(guide.shownFor(stepOf(tick), tick.getPlayer(), tick.getAnswer())));
			if (!holds.equals(held))
			{
				return Optional.of(String.format("%n%s, tick %d%n  held when played: %s%n  holds now:        %s", file.getFileName(), number, held, holds));
			}
		}
		return Optional.empty();
	}

	private Step stepOf(Recording.Tick tick)
	{
		if (tick.getStep() != null && !stepByKey.containsKey(tick.getStep()))
		{
			throw new IllegalStateException("The baked steps have no step " + tick.getStep() + " any more: make its recording again");
		}
		return stepByKey.get(tick.getStep());
	}
}
