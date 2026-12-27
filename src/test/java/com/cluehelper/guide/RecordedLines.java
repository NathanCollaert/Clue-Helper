package com.cluehelper.guide;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

/** What the box said in a recording, and where a recording and the files beside it lie. */
public final class RecordedLines
{
	public static final Path FOLDER = Recording.FOLDER;
	public static final String MOVES_ENDING = Recording.MOVES_ENDING;

	private RecordedLines()
	{
	}

	/** Each as it was shown, in order, and one that stayed once. Empty where the recording is gone. */
	public static List<String> of(String recording)
	{
		Recording.Reader reader = new Recording.Reader();
		List<String> lines = new ArrayList<>();
		for (String written : linesOf(recording, Recording.FILE_ENDING))
		{
			JsonElement shown = reader.next(written).getShown();
			String line = shown == null ? "" : inWords(shown.getAsJsonObject());
			if (!line.isEmpty() && (lines.isEmpty() || !lines.get(lines.size() - 1).equals(line)))
			{
				lines.add(line);
			}
		}
		return lines;
	}

	/** A line a piece. */
	public static List<String> movesOf(String recording)
	{
		return linesOf(recording, MOVES_ENDING);
	}

	/** Empty where the step ended before the first version answered. */
	public static Optional<String> firstVersionsWay(String recording)
	{
		List<String> lines = linesOf(recording, Recording.JUDGE_ENDING);
		return lines.isEmpty() ? Optional.empty() : Optional.of(String.join("\n", lines));
	}

	private static List<String> linesOf(String recording, String ending)
	{
		Path file = FOLDER.resolve(recording.replace(Recording.FILE_ENDING, ending));
		try
		{
			return Files.exists(file) ? Files.readAllLines(file) : List.of();
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The recording's file " + file + " cannot be read", e);
		}
	}

	private static String inWords(JsonObject shown)
	{
		Stream<String> now = Stream.ofNullable(shown.getAsJsonObject("now")).map(entry -> entry.getAsJsonObject("subStep").get("line").getAsString());
		Stream<String> danger = Stream.ofNullable(shown.get("danger")).map(JsonElement::getAsString);
		Stream<String> notes = StreamSupport.stream(shown.getAsJsonArray("notes").spliterator(), false).map(JsonElement::getAsString);
		Stream<String> missing = Stream.ofNullable(shown.get("missing")).map(none -> "Something is missing");
		return Stream.of(now, danger, notes, missing).flatMap(line -> line).collect(Collectors.joining(". "));
	}
}
