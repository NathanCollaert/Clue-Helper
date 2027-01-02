package com.cluehelper.guide;

import com.cluehelper.MadeUpAccount;
import com.cluehelper.model.Condition;
import com.cluehelper.player.PlayerState;
import com.cluehelper.route.Routes;
import com.cluehelper.show.MarksInJson;
import com.google.gson.ExclusionStrategy;
import com.google.gson.FieldAttributes;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;
import net.runelite.http.api.RuneLiteAPI;

/** The form of a recording: a JSON object a line, one for each tick, holding what is another than at the line before. */
final class Recording
{
	static final Path FOLDER = Path.of("..", "Clue-Helper-Recordings", "sessions");
	/** What is no whole play, beside the recordings and out of the repository. */
	static final Path BROKEN_OFF = FOLDER.resolveSibling("broken-off");
	/** What a newer play took the place of, out of the repository too. */
	static final Path REPLACED = FOLDER.resolveSibling("replaced");
	static final String FILE_ENDING = ".jsonl";
	/** Of the file beside a recording that says how long each piece of its way took. */
	static final String MOVES_ENDING = ".moves.jsonl";
	/** Of the file beside a recording that holds how the plugin's first version would have gone there. */
	static final String JUDGE_ENDING = ".judge.json";

	private static final String STEP = "step";
	private static final String PLAYER = "player";
	private static final String ANSWER = "answer";
	private static final String SHOWN = "shown";
	private static final String MARKED = "marked";
	private static final String CARRIED = "carried";
	private static final String WALK = "walk";
	private static final String VARPS = "varps";
	private static final String VARBITS = "varbits";

	private static final Gson GSON = RuneLiteAPI.GSON.newBuilder()
		// Route.toPutOn has a row as its key, which is written as text otherwise.
		.enableComplexMapKeySerialization()
		.registerTypeAdapter(WorldPoint.class, new TileAsText().nullSafe())
		.setExclusionStrategies(new VarsOfAPlayer())
		.create();

	private Recording()
	{
	}

	/** What the guide was given at a tick, and what it held then. */
	@Value
	static class Tick
	{
		/** Null for no step. */
		String step;
		PlayerState player;
		Routes.Answer answer;
		/** What the guide held, by shownInJson. Null for no box. */
		JsonElement shown;
		/** What was marked then, by MarksInJson. Null for nothing. A replay has no scene to find marks in. */
		JsonElement marked;
		/** Where the clicked crossing that carried the player then was taken. Null for none. A replay plays no click. */
		WorldPoint carried;
	}

	/** Writes the lines of one file, from its first on. For the client thread, which a player's varbits are asked on. */
	@RequiredArgsConstructor
	static final class Writer
	{
		/** The conditions whose vars are written. */
		private final List<Condition> leavesReadingANumber;
		private JsonObject playerBefore = new JsonObject();
		private Routes.Answer answerBefore;

		String next(Tick tick)
		{
			JsonObject player = inJson(tick.getPlayer());
			JsonObject line = new JsonObject();
			line.addProperty(STEP, tick.getStep());
			line.add(PLAYER, changes(playerBefore, player));
			// The guide tells answers apart by identity, so an equal one that was made anew is written again.
			if (tick.getAnswer() != answerBefore)
			{
				line.add(ANSWER, GSON.toJsonTree(tick.getAnswer()));
			}
			if (tick.getShown() != null)
			{
				line.add(SHOWN, tick.getShown());
			}
			if (tick.getMarked() != null)
			{
				line.add(MARKED, tick.getMarked());
			}
			if (tick.getCarried() != null)
			{
				line.add(CARRIED, GSON.toJsonTree(tick.getCarried(), WorldPoint.class));
			}
			playerBefore = player;
			answerBefore = tick.getAnswer();
			return line.toString();
		}

		private JsonObject inJson(PlayerState player)
		{
			JsonObject written = GSON.toJsonTree(player).getAsJsonObject();
			written.add(VARPS, valuesOf(true, player::varp));
			written.add(VARBITS, valuesOf(false, player::varbit));
			return written;
		}

		private JsonObject valuesOf(boolean varps, IntUnaryOperator valueOf)
		{
			JsonObject valueById = new JsonObject();
			Stream.concat(
					leavesReadingANumber.stream().map(Condition::getVar).filter(var -> var != null && var.isVarp() == varps).map(Condition.Var::getId),
					leavesReadingANumber.stream().map(Condition::getCooldown).filter(cooldown -> cooldown != null && cooldown.isVarp() == varps)
						.map(Condition.Cooldown::getId))
				.distinct()
				.sorted()
				.forEach(id -> valueById.addProperty(String.valueOf(id), valueOf.applyAsInt(id)));
			return valueById;
		}
	}

	/** Reads the lines of one file, from its first on and with none left out. */
	static final class Reader
	{
		private final JsonObject player = new JsonObject();
		private Routes.Answer answer;

		Tick next(String line)
		{
			JsonObject read = GSON.fromJson(line, JsonObject.class);
			change(player, read.getAsJsonObject(PLAYER));
			if (read.has(ANSWER))
			{
				answer = GSON.fromJson(read.get(ANSWER), Routes.Answer.class);
			}
			return new Tick(GSON.fromJson(read.get(STEP), String.class), playerFrom(player), answer, read.get(SHOWN), read.get(MARKED),
				GSON.fromJson(read.get(CARRIED), WorldPoint.class));
		}

		private static PlayerState playerFrom(JsonObject written)
		{
			int[] varps = new int[MadeUpAccount.MORE_THAN_ANY_VARP];
			valuesIn(written, VARPS).forEach((id, value) -> varps[id] = value);
			Map<Integer, Integer> varbits = valuesIn(written, VARBITS);
			return GSON.fromJson(written, PlayerState.class).toBuilder()
				.varps(varps)
				.varbits(id -> recorded(varbits, id))
				.build();
		}

		private static Map<Integer, Integer> valuesIn(JsonObject written, String vars)
		{
			return written.getAsJsonObject(vars).entrySet().stream()
				.collect(Collectors.toMap(value -> Integer.valueOf(value.getKey()), value -> value.getValue().getAsInt()));
		}

		private static int recorded(Map<Integer, Integer> varbits, int id)
		{
			if (!varbits.containsKey(id))
			{
				throw new IllegalStateException("The recording has no varbit " + id + ": make it again");
			}
			return varbits.get(id);
		}
	}

	/** Null for no box. Of the walk only its number of tiles and its two ends, since it is written at every tick. */
	static JsonElement shownInJson(Guide.Shown shown)
	{
		if (shown == null)
		{
			return null;
		}
		JsonObject written = GSON.toJsonTree(shown).getAsJsonObject();
		written.addProperty(WALK, MarksInJson.walkInWords(shown.getWalk()));
		if (shown.getCrossing() != null)
		{
			written.add("crossing", GSON.toJsonTree(shown.getCrossing().getRow().getTarget()));
		}
		return written;
	}

	/** What to change in one object to get another, objects within it the same way. Null for what is gone. */
	private static JsonObject changes(JsonObject before, JsonObject now)
	{
		JsonObject changes = new JsonObject();
		before.keySet().stream().filter(name -> !now.has(name)).forEach(gone -> changes.add(gone, JsonNull.INSTANCE));
		now.entrySet().forEach(entry ->
		{
			JsonElement was = before.get(entry.getKey());
			JsonElement is = entry.getValue();
			if (!is.equals(was))
			{
				boolean areObjects = was != null && was.isJsonObject() && is.isJsonObject();
				changes.add(entry.getKey(), areObjects ? changes(was.getAsJsonObject(), is.getAsJsonObject()) : is);
			}
		});
		return changes;
	}

	private static void change(JsonObject changed, JsonObject changes)
	{
		changes.entrySet().forEach(entry ->
		{
			JsonElement was = changed.get(entry.getKey());
			JsonElement is = entry.getValue();
			if (is.isJsonNull())
			{
				changed.remove(entry.getKey());
			}
			else if (was != null && was.isJsonObject() && is.isJsonObject())
			{
				change(was.getAsJsonObject(), is.getAsJsonObject());
			}
			else
			{
				changed.add(entry.getKey(), is);
			}
		});
	}

	/** "3200 3201 0". A route is mostly tiles. */
	private static final class TileAsText extends TypeAdapter<WorldPoint>
	{
		private static final String BETWEEN = " ";

		@Override
		public void write(JsonWriter out, WorldPoint tile) throws IOException
		{
			out.value(tile.getX() + BETWEEN + tile.getY() + BETWEEN + tile.getPlane());
		}

		@Override
		public WorldPoint read(JsonReader in) throws IOException
		{
			int[] numbers = Stream.of(in.nextString().split(BETWEEN)).mapToInt(Integer::parseInt).toArray();
			return new WorldPoint(numbers[0], numbers[1], numbers[2]);
		}
	}

	/** All varps are thousands of numbers, and the varbits are a function of the client. Both are written by id, only those a condition reads. */
	private static final class VarsOfAPlayer implements ExclusionStrategy
	{
		@Override
		public boolean shouldSkipField(FieldAttributes field)
		{
			return field.getDeclaringClass() == PlayerState.class && List.of(VARPS, VARBITS).contains(field.getName());
		}

		@Override
		public boolean shouldSkipClass(Class<?> type)
		{
			return false;
		}
	}
}
