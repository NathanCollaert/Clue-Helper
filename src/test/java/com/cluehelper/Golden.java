package com.cluehelper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/** A golden text file compared line by line, failing with every changed line and what to do about it. */
public final class Golden
{
	private static final int MOST_DIFF_LINES = 60;
	/** Above this many cells the changed middle is listed whole rather than diffed line by line. */
	private static final long MOST_DIFF_CELLS = 4_000_000L;

	private Golden()
	{
	}

	/** A classpath resource's lines, or none when it is missing. */
	public static List<String> resource(String name) throws IOException
	{
		try (InputStream in = Golden.class.getResourceAsStream(name))
		{
			if (in == null)
			{
				return List.of();
			}
			try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)))
			{
				return reader.lines().collect(Collectors.toList());
			}
		}
	}

	/**
	 * Writes {@code actual} to {@code actualFile}, then fails unless it equals {@code golden}.
	 *
	 * @param remedy what to do once the diff is read, such as which file to copy over which
	 */
	public static void assertMatches(String what, List<String> golden, List<String> actual, Path actualFile, String remedy) throws IOException
	{
		Files.createDirectories(actualFile.toAbsolutePath().getParent());
		Files.write(actualFile, actual, StandardCharsets.UTF_8);
		assertSameLines(what + " (actual in " + actualFile + ")", golden, actual, remedy);
	}

	/** Fails unless the lines are equal, listing the changed ones rather than the whole text. */
	public static void assertSameLines(String what, List<String> expected, List<String> actual, String remedy)
	{
		if (!expected.equals(actual))
		{
			throw new AssertionError(what + " differ: " + remedy + "\n" + diff(expected, actual));
		}
	}

	/** Each removed ({@code -}) and added ({@code +}) line with its line number, at most {@link #MOST_DIFF_LINES}. */
	static String diff(List<String> golden, List<String> actual)
	{
		int start = 0;
		while (start < golden.size() && start < actual.size() && golden.get(start).equals(actual.get(start)))
		{
			start++;
		}
		int goldenEnd = golden.size();
		int actualEnd = actual.size();
		while (goldenEnd > start && actualEnd > start && golden.get(goldenEnd - 1).equals(actual.get(actualEnd - 1)))
		{
			goldenEnd--;
			actualEnd--;
		}
		List<String> out = changedLines(golden.subList(start, goldenEnd), actual.subList(start, actualEnd), start);
		int shown = Math.min(out.size(), MOST_DIFF_LINES);
		return String.join("\n", out.subList(0, shown)) + (out.size() > shown ? "\n… " + (out.size() - shown) + " more" : "");
	}

	private static List<String> changedLines(List<String> golden, List<String> actual, int offset)
	{
		List<String> out = new ArrayList<>();
		if ((long) golden.size() * actual.size() > MOST_DIFF_CELLS)
		{
			golden.forEach(line -> out.add("- " + line));
			actual.forEach(line -> out.add("+ " + line));
			return out;
		}
		int[][] common = commonAfter(golden, actual);
		int g = 0;
		int a = 0;
		while (g < golden.size() || a < actual.size())
		{
			if (g < golden.size() && a < actual.size() && golden.get(g).equals(actual.get(a)))
			{
				g++;
				a++;
			}
			else if (a == actual.size() || g < golden.size() && common[g + 1][a] >= common[g][a + 1])
			{
				out.add("line " + (offset + g + 1) + " - " + golden.get(g++));
			}
			else
			{
				out.add("line " + (offset + a + 1) + " + " + actual.get(a++));
			}
		}
		return out;
	}

	/** {@code [g][a]}: the longest common subsequence of the lines from {@code g} and {@code a} on. */
	private static int[][] commonAfter(List<String> golden, List<String> actual)
	{
		int[][] common = new int[golden.size() + 1][actual.size() + 1];
		for (int g = golden.size() - 1; g >= 0; g--)
		{
			for (int a = actual.size() - 1; a >= 0; a--)
			{
				common[g][a] = golden.get(g).equals(actual.get(a)) ? common[g + 1][a + 1] + 1 : Math.max(common[g + 1][a], common[g][a + 1]);
			}
		}
		return common;
	}
}
