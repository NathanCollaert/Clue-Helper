package com.cluehelper.campaign;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.Assume;

/**
 * The campaign's golden recordings, in the shared form the recordings repo keeps them in. A recording holds only what is
 * its own: a large value (a quest list, a bank, the house) is stored once in {@code shared-values.tsv} and named by its
 * hash, the banked snapshot is what differs from the carried one, and item names come from {@code item-names.tsv}. The
 * outcome the tester signed off is a block in its tier's {@code expected.txt}, the one file an accepted change rewrites.
 */
final class Goldens
{
	private static final String SHARED_VALUES = "shared-values.tsv";
	private static final String ITEM_NAMES = "item-names.tsv";
	private static final String EXPECTED = "expected.txt";
	/** A value shorter than this stays in the recording, where it is read at a glance. */
	private static final int SHARED_MIN_CHARS = 256;
	private static final int HASH_CHARS = 12;
	private static final Pattern ITEM_NAME = Pattern.compile("getItemDefinition\\((\\d+)\\)\\.getName\\(\\)");
	private static final Set<String> OWN_FIELDS = Set.of("player", "banked", "bankedChanges", "client", "expected");

	private static final String KEY = "# ";
	/** Played again within this many tiles of where it last started, a step keeps one start: the new recording. */
	private static final int SAME_START_TILES = 32;
	private static final String EARLIER_START = "-start";
	private static final String ROUTE = "route ";
	private static final String GUIDE = "guide ";
	private static final String TARGET = "target ";

	private final Path folder = CampaignFiles.GOLDENS;
	private final Map<String, String> sharedValues;
	private final Map<Integer, String> itemNames;
	/** Tier to key to outcome. */
	private final Map<String, Map<String, Outcome>> expected = new TreeMap<>();

	private Goldens(Map<String, String> sharedValues, Map<Integer, String> itemNames)
	{
		this.sharedValues = sharedValues;
		this.itemNames = itemNames;
	}

	static Goldens open() throws IOException
	{
		Path folder = CampaignFiles.GOLDENS;
		if (!Files.isDirectory(folder))
		{
			throw new IllegalStateException(folder.toAbsolutePath().normalize() + " is missing: clone Clue-Helper-Recordings beside the plugin");
		}
		Map<String, String> shared = new TreeMap<>();
		Map<Integer, String> names = new TreeMap<>();
		for (String[] row : rows(folder.resolve(SHARED_VALUES)))
		{
			shared.put(row[0], row[1]);
		}
		for (String[] row : rows(folder.resolve(ITEM_NAMES)))
		{
			names.put(Integer.parseInt(row[0]), row[1]);
		}
		return new Goldens(shared, names);
	}

	/** Every item name the recordings were given, by id. */
	Map<Integer, String> itemNames()
	{
		return Map.copyOf(itemNames);
	}

	/** For a test: skipped on a machine without the recordings, failed in CI, where they must be there. */
	static Goldens openForTest() throws IOException
	{
		boolean present = Files.isDirectory(CampaignFiles.GOLDENS);
		if (!present && System.getenv("CI") == null)
		{
			Assume.assumeTrue(CampaignFiles.GOLDENS + " is missing: clone Clue-Helper-Recordings beside the plugin to replay the campaign", false);
		}
		return open();
	}

	List<Path> files() throws IOException
	{
		try (Stream<Path> files = Files.walk(folder))
		{
			return files.filter(file -> file.getFileName().toString().endsWith(CampaignFiles.RECORDING_SUFFIX)).sorted().collect(Collectors.toList());
		}
	}

	CampaignRecording read(Path file) throws IOException
	{
		JsonObject tree = CampaignFiles.readTree(file);
		JsonObject shared = remove(tree, "shared");
		for (Map.Entry<String, JsonElement> entry : shared.entrySet())
		{
			String[] path = entry.getKey().split("\\.");
			JsonElement value = sharedValue(entry.getValue().getAsString());
			(path.length == 1 ? tree : tree.getAsJsonObject(path[0])).add(path[path.length - 1], value);
		}
		JsonObject bankedChanges = remove(tree, "bankedChanges");
		if (bankedChanges != null)
		{
			tree.add("banked", withChanges(tree.getAsJsonObject("player"), bankedChanges));
		}
		JsonArray named = (JsonArray) tree.remove("itemNames");
		JsonObject client = tree.getAsJsonObject("client");
		named.forEach(id -> client.addProperty("getItemDefinition(" + id.getAsInt() + ").getName()", itemNames.get(id.getAsInt())));
		CampaignRecording recording = CampaignFiles.GSON.fromJson(tree, CampaignRecording.class);
		recording.expected = expected(recording.tier).get(expectedKey(recording));
		if (recording.expected == null)
		{
			throw new IllegalStateException(file + ": no expected outcome for " + expectedKey(recording) + " in " + folder.resolve(recording.tier).resolve(EXPECTED));
		}
		return recording;
	}

	/** A finished step, recorded in {@code staging} with its scene: its inputs, the values it shares and its outcome. */
	void add(CampaignRecording recording, Path staging) throws IOException
	{
		Path file = CampaignFiles.goldenFile(recording.tier, recording.key);
		keepEarlierStart(file, recording);
		CampaignFiles.writeTree(file, sharedForm(recording));
		if (recording.sceneFile != null)
		{
			Files.move(staging.resolve(recording.sceneFile), file.resolveSibling(recording.sceneFile), StandardCopyOption.REPLACE_EXISTING);
		}
		writeTables();
		accept(recording, recording.expected);
	}

	void accept(CampaignRecording recording, Outcome outcome) throws IOException
	{
		Map<String, Outcome> tier = expected(recording.tier);
		tier.put(expectedKey(recording), outcome);
		recording.expected = outcome;
		List<String> lines = new ArrayList<>();
		tier.forEach((key, signedOff) -> lines.addAll(block(key, signedOff)));
		writeLines(folder.resolve(recording.tier).resolve(EXPECTED), lines.stream());
	}

	/**
	 * Played again from elsewhere, the step's last recording stays as an earlier start, with its scene and signed-off
	 * outcome, so a route that start brought out keeps its test. From about the same tile, the replay replaces it.
	 */
	private void keepEarlierStart(Path file, CampaignRecording replayed) throws IOException
	{
		if (!Files.exists(file))
		{
			return;
		}
		JsonObject earlier = CampaignFiles.readTree(file);
		int[] startedAt = CampaignFiles.GSON.fromJson(earlier.get("startTile"), int[].class);
		if (isSameStart(startedAt, replayed.startTile))
		{
			return;
		}
		String name = CampaignFiles.slug(replayed.key) + EARLIER_START;
		int start = 1;
		while (Files.exists(file.resolveSibling(name + start + CampaignFiles.RECORDING_SUFFIX)))
		{
			start++;
		}
		JsonElement scene = earlier.get("sceneFile");
		if (scene != null && !scene.isJsonNull())
		{
			String movedScene = name + start + CampaignFiles.SCENE_SUFFIX;
			Files.move(file.resolveSibling(scene.getAsString()), file.resolveSibling(movedScene));
			earlier.addProperty("sceneFile", movedScene);
		}
		earlier.addProperty("earlierStart", start);
		CampaignFiles.writeTree(file.resolveSibling(name + start + CampaignFiles.RECORDING_SUFFIX), earlier);
		Files.delete(file);
		Map<String, Outcome> tier = expected(replayed.tier);
		tier.put(expectedKey(replayed.key, start), tier.get(replayed.key));
	}

	private static boolean isSameStart(int[] before, int[] now)
	{
		return before != null && now != null && before[2] == now[2]
			&& Math.max(Math.abs(before[0] - now[0]), Math.abs(before[1] - now[1])) <= SAME_START_TILES;
	}

	/** Its block in {@code expected.txt}: the step's key, and for an earlier start which one. */
	private static String expectedKey(CampaignRecording recording)
	{
		return expectedKey(recording.key, recording.earlierStart);
	}

	private static String expectedKey(String key, int earlierStart)
	{
		return earlierStart == 0 ? key : key + " @start " + earlierStart;
	}

	private JsonObject sharedForm(CampaignRecording recording)
	{
		JsonObject tree = CampaignFiles.GSON.toJsonTree(recording).getAsJsonObject();
		tree.remove("expected");
		JsonObject shared = new JsonObject();
		JsonObject player = tree.getAsJsonObject("player");
		JsonObject banked = remove(tree, "banked");
		if (banked != null)
		{
			tree.add("bankedChanges", share("bankedChanges.", changes(player, banked), shared));
		}
		share("player.", player, shared);
		share("", tree, shared);
		tree.add("shared", shared);
		tree.add("itemNames", namedItems(tree.getAsJsonObject("client")));
		return tree;
	}

	/** Moves each large object or list among {@code values}' fields into the table, naming it in {@code shared}. */
	private JsonObject share(String prefix, JsonObject values, JsonObject shared)
	{
		for (String field : new ArrayList<>(values.keySet()))
		{
			JsonElement value = values.get(field);
			String json = CampaignFiles.COMPACT.toJson(value);
			if (!OWN_FIELDS.contains(field) && (value.isJsonObject() || value.isJsonArray()) && json.length() >= SHARED_MIN_CHARS)
			{
				String hash = hash(json);
				sharedValues.put(hash, json);
				shared.addProperty(prefix + field, hash);
				values.remove(field);
			}
		}
		return values;
	}

	/** Takes out each item name the table already has, adding the names it lacks; a name that differs stays. */
	private JsonArray namedItems(JsonObject client)
	{
		Set<Integer> named = new TreeSet<>();
		for (String call : new ArrayList<>(client.keySet()))
		{
			Matcher item = ITEM_NAME.matcher(call);
			if (item.matches())
			{
				int id = Integer.parseInt(item.group(1));
				String name = client.get(call).getAsString();
				if (itemNames.putIfAbsent(id, name) == null || itemNames.get(id).equals(name))
				{
					named.add(id);
					client.remove(call);
				}
			}
		}
		JsonArray ids = new JsonArray();
		named.forEach(ids::add);
		return ids;
	}

	private void writeTables() throws IOException
	{
		writeLines(folder.resolve(SHARED_VALUES), sharedValues.entrySet().stream().map(row -> row.getKey() + "\t" + row.getValue()));
		writeLines(folder.resolve(ITEM_NAMES), itemNames.entrySet().stream().map(row -> row.getKey() + "\t" + row.getValue()));
	}

	private Map<String, Outcome> expected(String tier)
	{
		return expected.computeIfAbsent(tier, this::readExpected);
	}

	private Map<String, Outcome> readExpected(String tier)
	{
		Path file = folder.resolve(tier).resolve(EXPECTED);
		Map<String, Outcome> outcomes = new TreeMap<>();
		try
		{
			List<String> lines = Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of();
			for (int at = 0; at < lines.size(); )
			{
				String key = lines.get(at++).substring(KEY.length());
				List<String> route = new ArrayList<>();
				List<String> guide = new ArrayList<>();
				List<String> targets = new ArrayList<>();
				for (; at < lines.size() && !lines.get(at).isEmpty(); at++)
				{
					String line = lines.get(at);
					(line.startsWith(ROUTE) ? route : line.startsWith(GUIDE) ? guide : targets).add(line.substring(line.indexOf(' ') + 1));
				}
				at++;
				outcomes.put(key, new Outcome(route, guide, targets));
			}
		}
		catch (IOException e)
		{
			throw new IllegalStateException("reading " + file, e);
		}
		return outcomes;
	}

	private static List<String> block(String key, Outcome outcome)
	{
		List<String> lines = new ArrayList<>();
		lines.add(KEY + key);
		outcome.getRoute().forEach(line -> lines.add(ROUTE + line));
		outcome.getGuide().forEach(line -> lines.add(GUIDE + line));
		outcome.getTargets().forEach(line -> lines.add(TARGET + line));
		lines.add("");
		return lines;
	}

	private JsonElement sharedValue(String hash)
	{
		String json = sharedValues.get(hash);
		if (json == null)
		{
			throw new IllegalStateException("no shared value " + hash + " in " + folder.resolve(SHARED_VALUES));
		}
		return new JsonParser().parse(json);
	}

	/** What {@code banked} changes in {@code player}: a field it sets differently, or a null for one it lacks. */
	private static JsonObject changes(JsonObject player, JsonObject banked)
	{
		JsonObject changes = new JsonObject();
		Set<String> fields = new HashSet<>(player.keySet());
		fields.addAll(banked.keySet());
		for (String field : fields)
		{
			JsonElement value = banked.has(field) ? banked.get(field) : JsonNull.INSTANCE;
			if (!value.equals(player.has(field) ? player.get(field) : JsonNull.INSTANCE))
			{
				changes.add(field, value);
			}
		}
		return changes;
	}

	private static JsonObject withChanges(JsonObject player, JsonObject changes)
	{
		JsonObject banked = player.deepCopy();
		changes.entrySet().forEach(change ->
		{
			if (change.getValue().isJsonNull())
			{
				banked.remove(change.getKey());
			}
			else
			{
				banked.add(change.getKey(), change.getValue());
			}
		});
		return banked;
	}

	private static JsonObject remove(JsonObject tree, String field)
	{
		JsonElement value = tree.remove(field);
		return value == null ? null : value.getAsJsonObject();
	}

	/** With LF line ends on every machine, so a file written on Windows diffs cleanly against one written in CI. */
	private static void writeLines(Path file, Stream<String> lines) throws IOException
	{
		Files.write(file, lines.map(line -> line + "\n").collect(Collectors.joining()).getBytes(StandardCharsets.UTF_8));
	}

	private static List<String[]> rows(Path file) throws IOException
	{
		if (!Files.exists(file))
		{
			return List.of();
		}
		return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(line -> line.split("\t", 2)).collect(Collectors.toList());
	}

	private static String hash(String json)
	{
		try
		{
			byte[] digest = MessageDigest.getInstance("SHA-1").digest(json.getBytes(StandardCharsets.UTF_8));
			StringBuilder hex = new StringBuilder();
			for (int i = 0; hex.length() < HASH_CHARS; i++)
			{
				hex.append(String.format("%02x", digest[i]));
			}
			return hex.toString();
		}
		catch (NoSuchAlgorithmException e)
		{
			throw new IllegalStateException("SHA-1", e);
		}
	}
}
