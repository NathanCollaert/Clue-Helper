package com.cluehelper;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * The repos that sit beside the plugin's main checkout: Clue-Helper-Tools (the data pipeline, campaign progress and
 * bug reports) and Clue-Helper-Recordings (the campaign's golden recordings). Gradle passes their folder, found
 * through git, so a session worktree reaches the same two; without Gradle they are beside the working directory.
 */
public final class Siblings
{
	private static final Path FOLDER = Paths.get(System.getProperty("cluehelper.siblings", ".."));
	public static final Path TOOLS = FOLDER.resolve("Clue-Helper-Tools");
	public static final Path RECORDINGS = FOLDER.resolve("Clue-Helper-Recordings");

	private Siblings()
	{
	}
}
