package com.cluehelper.guide;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Step;
import com.cluehelper.travel.Course;
import com.google.gson.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Function;
import java.util.stream.*;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import net.runelite.http.api.RuneLiteAPI;

/** Gives what was played in the client to the guide as it is now. */
@Slf4j
public final class Replay
{
	private static final String NOW = "now";

	private final Map<String, Step> stepByKey = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
		.flatMap(step -> Stream.of(step, step.getAfterwards()))
		.filter(Objects::nonNull)
		.collect(Collectors.toMap(Step::getKey, Function.identity()));

	/** What the box held at a tick when it was played, and what it holds there now. Null for no box. */
	@Value
	static class Difference
	{
		int tick;
		JsonElement held;
		JsonElement holds;

		/** By the box's line, or where that is the same by the line after it, or by what else is another. */
		String inWords()
		{
			String line = lineNow(holds);
			if (!lineNow(held).equals(line))
			{
				return "Was: " + lineNow(held) + "\nNow: " + line;
			}
			if (!lineAfter(held).equals(lineAfter(holds)))
			{
				return "After \"" + line + "\"\nWas: " + lineAfter(held) + "\nNow: " + lineAfter(holds);
			}
			return "At \"" + line + "\" this is another: " + Stream.of(held, holds)
				.flatMap(shown -> shown.getAsJsonObject().keySet().stream())
				.distinct()
				.filter(name -> !Objects.equals(held.getAsJsonObject().get(name), holds.getAsJsonObject().get(name)))
				.map(name -> name.equals(NOW) ? "the line's pictures or target" : name)
				.collect(Collectors.joining(", "));
		}

		private static String lineNow(JsonElement shown)
		{
			if (shown == null)
			{
				return "no box";
			}
			JsonObject now = shown.getAsJsonObject().getAsJsonObject(NOW);
			return now == null ? "no line" : lineOf(now.getAsJsonObject("subStep"));
		}

		private static String lineAfter(JsonElement shown)
		{
			JsonObject after = shown == null ? null : shown.getAsJsonObject().getAsJsonObject("after");
			return after == null ? "nothing" : lineOf(after);
		}

		private static String lineOf(JsonObject subStep)
		{
			return subStep.get("line").getAsString().replaceAll("[\\[\\]{}]", "");
		}
	}

	/** The first difference in words, or that the recording no longer reads. Empty where the guide holds what it held then. */
	public Optional<String> whatChangedSince(String recording)
	{
		try
		{
			return firstDifferenceIn(recording).map(Difference::inWords);
		}
		catch (RuntimeException e)
		{
			log.warn("The recording {} cannot be replayed", recording, e);
			return Optional.of("Its recording cannot be read any more: the log says why.");
		}
	}

	/**
	 * Empty where the guide holds at every tick what it held then. A recording that no longer reads is an error.
	 *
	 * @param recording its file's name
	 */
	Optional<Difference> firstDifferenceIn(String recording)
	{
		Guide guide = GuideOutsideTheGame.started();
		Recording.Reader reader = new Recording.Reader();
		int number = 0;
		for (String line : linesOf(recording))
		{
			number++;
			Recording.Tick tick = reader.next(line);
			guide.carriedOver = carriedOver(tick);
			JsonElement holds = Recording.shownInJson(guide.shownFor(stepOf(tick), tick.getPlayer(), tick.getAnswer()));
			if (!String.valueOf(holds).equals(String.valueOf(tick.getShown())))
			{
				return Optional.of(new Difference(number, tick.getShown(), holds));
			}
		}
		return Optional.empty();
	}

	/** The crossing of the route that was taken where the recording says. Null for none. */
	private static Course.Crossing carriedOver(Recording.Tick tick)
	{
		return tick.getCarried() == null ? null : tick.getAnswer().getRoute().getStretches().stream()
			.flatMap(stretch -> stretch.getCrossings().stream())
			.filter(crossing -> crossing.getTakenAt().equals(tick.getCarried()))
			.findFirst()
			.orElse(null);
	}

	private static List<String> linesOf(String recording)
	{
		try
		{
			return Files.readAllLines(Recording.FOLDER.resolve(recording));
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The recording " + recording + " cannot be read", e);
		}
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
