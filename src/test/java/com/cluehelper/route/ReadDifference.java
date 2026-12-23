package com.cluehelper.route;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import lombok.Value;

/**
 * A difference between v2's routes and the judge's that has been read, with its why: a row of the hand table. It stands
 * for every account and start the difference turns up at, with a stop at a bank allowed and without.
 */
@Value
class ReadDifference
{
	static final Path TABLE = Path.of("..", "Clue-Helper-Tools", "hand", "judge-differences-routes.tsv");
	private static final String HEADING = "difference\t";
	private static final String ANY_STEP = "any";
	private static final String NOT_SLOWER = "-";
	private static final int CELLS = 7;

	String difference;
	String step;
	String onlyTheJudges;
	String onlyV2s;
	/** In half ticks: how much slower v2 was when this was read. */
	int slowerByAtMost;
	String why;

	static List<ReadDifference> all() throws IOException
	{
		return Files.readAllLines(TABLE).stream()
			.filter(line -> !line.startsWith("#") && !line.startsWith(HEADING))
			.map(ReadDifference::read)
			.collect(Collectors.toList());
	}

	private static ReadDifference read(String line)
	{
		String[] cells = line.split("\t", -1);
		if (cells.length != CELLS)
		{
			throw new IllegalStateException(TABLE + " has a row of " + cells.length + " cells and not " + CELLS + ": " + line);
		}
		int slowerByAtMost = cells[4].equals(NOT_SLOWER) ? 0 : (int) (Double.parseDouble(cells[4]) * 2);
		return new ReadDifference(cells[0], cells[1], cells[2], cells[3], slowerByAtMost, cells[5]);
	}

	/** A difference that grew since it was read is a new one. */
	boolean covers(JudgeComparison.Compared one)
	{
		return one.isADifference() && difference.equals(one.getVerdict()) && (step.equals(ANY_STEP) || step.equals(one.getStep()))
			&& onlyTheJudges.equals(one.getOnlyTheJudges()) && onlyV2s.equals(one.getOnlyV2s()) && one.getSlowerBy() <= slowerByAtMost;
	}
}
