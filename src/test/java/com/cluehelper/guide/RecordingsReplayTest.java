package com.cluehelper.guide;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.Test;

/** What was played in the client, given to the guide again: at every tick it holds what it held then. */
public class RecordingsReplayTest
{
	@Test
	public void theGuideHoldsWhatItHeldWhenItWasPlayed() throws IOException
	{
		assumeTrue("Skipped: no recordings at " + Recording.FOLDER.toAbsolutePath(), Files.isDirectory(Recording.FOLDER));
		Replay replay = new Replay();
		StringBuilder differences = new StringBuilder();
		for (String recording : recordings())
		{
			replay.firstDifferenceIn(recording).ifPresent(difference -> differences.append(String.format("%n%s, tick %d%n  held when played: %s%n  holds now:        %s",
				recording, difference.getTick(), difference.getHeld(), difference.getHolds())));
		}
		assertEquals("", differences.toString());
	}

	private static List<String> recordings() throws IOException
	{
		try (Stream<Path> files = Files.list(Recording.FOLDER))
		{
			return files.map(file -> file.getFileName().toString())
				.filter(name -> name.endsWith(Recording.FILE_ENDING) && !name.endsWith(Recording.MOVES_ENDING))
				.sorted()
				.collect(Collectors.toList());
		}
	}
}
