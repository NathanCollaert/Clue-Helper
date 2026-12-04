package com.cluehelper.campaign;

import com.cluehelper.Siblings;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Where the campaign keeps its files, and the one-file form of a recording: plain JSON with its expected outcome
 * inside, for staging and bug reports. The goldens use the shared form of {@link Goldens}.
 */
public final class CampaignFiles
{
	/** The golden recordings, one folder per tier, in the public Clue-Helper-Recordings repo. */
	public static final Path GOLDENS = Siblings.RECORDINGS.resolve("campaign");
	/** Progress and bug reports stay out of the public repos, in Clue-Helper-Tools. */
	public static final Path LOCAL = Siblings.TOOLS.resolve("tools/campaign");
	public static final Path BUGS = LOCAL.resolve("bugs");
	public static final Path PROGRESS = LOCAL.resolve("progress.json");
	/** The golden test's report: each changed key with {@code route} or {@code ticks}, and the page that shows why. */
	public static final Path CHANGED = Paths.get("build/campaign/changed.txt");
	public static final Path CHANGED_PAGE = Paths.get("build/campaign/changed.html");
	/** The same steps by their clue text, for a pull request or a run summary to show. */
	public static final Path CHANGED_SUMMARY = Paths.get("build/campaign/changed.md");
	static final String RECORDING_SUFFIX = ".json";
	static final String SCENE_SUFFIX = ".scene.gz";
	private static final int SLUG_CHARS = 48;

	static final Gson GSON = new Gson();
	/** For what is written: a {@code =} or {@code <} stays as it is. */
	static final Gson COMPACT = new GsonBuilder().disableHtmlEscaping().create();

	private CampaignFiles()
	{
	}

	/** Short and unique per key: long cryptic texts share their first words. */
	public static String slug(String key)
	{
		String words = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
		return words.substring(0, Math.min(SLUG_CHARS, words.length())) + "-" + Integer.toHexString(key.hashCode());
	}

	static Path goldenFile(String tier, String key)
	{
		return GOLDENS.resolve(tier).resolve(slug(key) + RECORDING_SUFFIX);
	}

	static CampaignRecording read(Path file) throws IOException
	{
		return GSON.fromJson(readTree(file), CampaignRecording.class);
	}

	static void write(Path file, CampaignRecording recording) throws IOException
	{
		writeTree(file, GSON.toJsonTree(recording).getAsJsonObject());
	}

	static JsonObject readTree(Path file) throws IOException
	{
		try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8))
		{
			return new JsonParser().parse(in).getAsJsonObject();
		}
	}

	/**
	 * One field per line, sorted, each value compact on its line, so a diff names the fields that changed. Inside a value
	 * the order is kept as recorded: the planner's ties follow the order of the snapshot's maps.
	 */
	static void writeTree(Path file, JsonObject tree) throws IOException
	{
		String fields = tree.entrySet().stream()
			.sorted(Map.Entry.comparingByKey())
			.map(field -> "  " + COMPACT.toJson(field.getKey()) + ": " + COMPACT.toJson(field.getValue()))
			.collect(Collectors.joining(",\n"));
		Files.createDirectories(file.getParent());
		Files.write(file, ("{\n" + fields + "\n}\n").getBytes(StandardCharsets.UTF_8));
	}
}
