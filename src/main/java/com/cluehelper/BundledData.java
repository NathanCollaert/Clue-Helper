package com.cluehelper;

import com.cluehelper.player.RuneModel;
import com.cluehelper.route.WalkData;
import com.cluehelper.step.StepIndex;
import com.cluehelper.transport.Catalog;
import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import javax.inject.*;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/** The data files the plugin ships, read off the client thread from the plugin's first start on. */
@Slf4j
@Singleton
public class BundledData
{
	@Getter
	final CompletableFuture<Catalog> catalog = new CompletableFuture<>();
	final CompletableFuture<StepIndex> steps = new CompletableFuture<>();
	/** Null inside when the walk data is unreadable: no routes are planned. */
	@Getter
	final CompletableFuture<WalkData> walk = new CompletableFuture<>();
	/** Null inside when the rune data is unreadable: the player is never read. */
	@Getter
	final CompletableFuture<RuneModel> runes = new CompletableFuture<>();
	/** A data file could not be read, so the guide has nothing to work from. */
	@Getter
	volatile boolean unreadable;
	@Inject
	BackgroundThread executor;
	@Inject
	Gson gson;
	boolean loading;

	/** Call from start-up: RuneLite also creates the plugins it never starts, and those should read nothing. */
	void load()
	{
		if (loading)
		{
			return;
		}
		loading = true;
		executor.execute(() -> catalog.complete(orElse(() -> Catalog.read(gson), Catalog.EMPTY,
			"catalog is unreadable: no teleports will be offered")));
		executor.execute(() -> steps.complete(orElse(() -> StepIndex.read(gson), StepIndex.empty(),
			"step data is unreadable: every step resolves as unknown")));
		executor.execute(() -> walk.complete(orElse(() -> WalkData.load(gson), null,
			"walk data is unreadable: no routes will be planned")));
		executor.execute(() -> runes.complete(orElse(() -> RuneModel.read(gson), null,
			"rune data is unreadable: the player is never read")));
	}

	/** Blocks while the load is still running, which only a step right after start-up can hit. */
	public StepIndex stepIndex()
	{
		return steps.join();
	}

	/** A JSON resource beside {@code type}; missing or unreadable is an {@link IllegalStateException}. */
	public static <T> T read(Gson gson, Class<T> type, String file)
	{
		try (InputStream in = open(type, file))
		{
			return gson.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), type);
		}
		catch (IOException e)
		{
			throw new IllegalStateException("can't read " + file, e);
		}
	}

	/** A resource beside {@code type}; missing is an {@link IllegalStateException}. */
	public static InputStream open(Class<?> type, String file)
	{
		InputStream in = type.getResourceAsStream(file);
		if (in == null)
		{
			throw new IllegalStateException(file + " is missing");
		}
		return in;
	}

	/** Runs on the load thread, so any failure falls back rather than leaving the future failed. */
	private <T> T orElse(Callable<T> read, T fallback, String failure)
	{
		try
		{
			return read.call();
		}
		catch (Exception e)
		{
			log.warn("the bundled {}", failure, e);
			unreadable = true;
			return fallback;
		}
	}
}
