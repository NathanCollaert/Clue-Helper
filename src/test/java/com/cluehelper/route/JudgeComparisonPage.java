package com.cluehelper.route;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.*;
import lombok.RequiredArgsConstructor;
import lombok.Value;

/**
 * The page a comparison with the judge is read from: what fails first, then the differences that have been read, then
 * the cases with another route that are no failure, each as groups of cases that differ by the same moves.
 */
@RequiredArgsConstructor
class JudgeComparisonPage
{
	private static final String STYLE = "body{font:14px system-ui;margin:24px;background:#1e1e1e;color:#fff}table{border-collapse:collapse;margin:8px 0 24px}"
		+ "td,th{border:1px solid #5a5a5a;padding:4px 8px;text-align:left;vertical-align:top}th,h2,h3{color:#dc8a00}td.number{text-align:right}"
		+ "summary{cursor:pointer;color:#a5a5a5}.route{color:#c6c6c6}";
	private static final String ONLY_V2 = "only v2";
	private static final int STEPS_NAMED_AT_ONCE = 3;

	private final String title;
	private final List<JudgeComparison.Compared> compared;
	private final List<ReadDifference> read;

	/** The cases one line of the page stands for. */
	@Value
	private static class Group
	{
		String whatDiffers;
		/** Empty where the difference is not one of the step's own. */
		String step;
		String onlyTheJudges;
		String onlyV2s;
	}

	String written(String howItWasAsked, List<ReadDifference> rowsNoCaseNeeds)
	{
		Map<Boolean, List<JudgeComparison.Compared>> byRead = compared.stream()
			.filter(JudgeComparison.Compared::isADifference)
			.collect(Collectors.partitioningBy(one -> whyOf(one).isPresent()));
		List<JudgeComparison.Compared> slowerWithAStop = compared.stream().filter(JudgeComparison.Compared::isSlowerThanWithoutAStop).collect(Collectors.toList());
		StringBuilder page = new StringBuilder("<!doctype html><html lang=\"en\"><meta charset=\"utf-8\"><title>").append(title).append("</title><style>").append(STYLE)
			.append("</style><h1>").append(title).append("</h1><p>").append(howItWasAsked)
			.append(" Every case is asked twice: without a stop at a bank and with one allowed. The judge's route is counted on v2's times: its teleports as "
				+ "v2's rows, its stop as v2's stop, v2's own course between. Times are in ticks. A cape's spellbook change counts "
				+ "at its price on both sides, so a route that keeps one is called quicker where it takes less than that price longer. A line stands for every case that differs by the same "
				+ "moves, and shows the one with the largest gap.</p>")
			.append("<h2>Fails (").append(byRead.get(false).size() + slowerWithAStop.size()).append(")</h2>");
		page.append(groupsOf(byRead.get(false), true));
		if (!slowerWithAStop.isEmpty())
		{
			page.append("<h3>v2 with a stop allowed is slower than v2 without</h3>").append(groupsOf(slowerWithAStop, true));
		}
		page.append("<h2>Read before (").append(byRead.get(true).size()).append(")</h2>").append(groupsOf(byRead.get(true), true));
		if (!rowsNoCaseNeeds.isEmpty())
		{
			page.append("<h2>Rows of the table no case needed</h2><ul>");
			rowsNoCaseNeeds.forEach(row -> page.append("<li>").append(escaped(row.toString())).append("</li>"));
			page.append("</ul>");
		}
		List<JudgeComparison.Compared> listed = compared.stream()
			.filter(one -> !one.isADifference() && isAnotherRoute(one))
			.collect(Collectors.toList());
		page.append("<h2>Another route, no failure (").append(listed.size()).append(")</h2>");
		listed.stream().collect(Collectors.groupingBy(JudgeComparisonPage::whatDiffersIn, TreeMap::new, Collectors.toList()))
			.forEach((whatDiffers, cases) -> page.append("<h3>").append(whatDiffers).append(" (").append(cases.size()).append(")</h3>").append(groupsOf(cases, false)));
		return page.append("<h2>By verdict</h2>").append(countsBy(one -> one.getWhich() + one.getVerdict()))
			.append("<h2>By account</h2>").append(countsBy(JudgeComparison.Compared::getAccount))
			.append("<h2>By step</h2><details><summary>Every step</summary>").append(countsBy(JudgeComparison.Compared::getStep)).append("</details></html>")
			.toString();
	}

	private Optional<String> whyOf(JudgeComparison.Compared one)
	{
		return read.stream().filter(row -> row.covers(one)).map(ReadDifference::getWhy).findFirst();
	}

	private static boolean isAnotherRoute(JudgeComparison.Compared one)
	{
		return one.getVerdict().contains(", ") && !(one.getSlowerBy() == 0 && one.getVerdict().endsWith(JudgeComparison.THE_SAME_ROUTE));
	}

	/** "another bank" for "quicker, another bank". */
	private static String whatDiffersIn(JudgeComparison.Compared one)
	{
		return one.getVerdict().substring(one.getVerdict().indexOf(", ") + 2);
	}

	private static Group groupOf(JudgeComparison.Compared one)
	{
		if (one.isADifference())
		{
			return new Group(one.getVerdict(), one.isOfTheStep() ? one.getStep() : "", one.getOnlyTheJudges(), one.getOnlyV2s());
		}
		// Where no difference is to be judged, what v2 does is enough to tell one group from another.
		boolean v2HasAMoveOfItsOwn = !one.getOnlyV2s().equals(JudgeComparison.NO_MOVE);
		return new Group(whatDiffersIn(one), "", v2HasAMoveOfItsOwn ? "various" : one.getOnlyTheJudges(), one.getOnlyV2s());
	}

	private String groupsOf(List<JudgeComparison.Compared> cases, boolean isToRead)
	{
		if (cases.isEmpty())
		{
			return "<p>None.</p>";
		}
		Comparator<JudgeComparison.Compared> byGap = Comparator.comparingInt(one -> isToRead ? Math.max(one.getSlowerBy(), 0) : -one.getSlowerBy());
		StringBuilder table = new StringBuilder("<table><tr>" + (isToRead ? "<th>Difference</th>" : "") + "<th>Only the judge's</th><th>Only v2's</th><th>Cases</th><th>Accounts</th><th>Steps</th><th>v2 "
			+ (isToRead ? "slower" : "quicker") + " by at most</th><th>The one with the largest gap</th>" + (isToRead ? "<th>Why</th>" : "") + "</tr>");
		cases.stream().collect(Collectors.groupingBy(JudgeComparisonPage::groupOf)).entrySet().stream()
			.sorted(Comparator.comparing((Map.Entry<Group, List<JudgeComparison.Compared>> group) -> group.getValue().stream().max(byGap).orElseThrow(), byGap.reversed())
				.thenComparing(group -> -group.getValue().size()))
			.forEach(group ->
			{
				JudgeComparison.Compared largest = group.getValue().stream().max(byGap).orElseThrow();
				table.append("<tr>").append(isToRead ? cell(group.getKey().getWhatDiffers()) : "").append(cell(group.getKey().getOnlyTheJudges())).append(cell(group.getKey().getOnlyV2s()))
					.append(number(group.getValue().size())).append(number(countOf(group.getValue(), JudgeComparison.Compared::getAccount)))
					.append("<td>").append(stepsIn(group.getValue())).append("</td>").append(number((isToRead ? Math.max(largest.getSlowerBy(), 0) : -largest.getSlowerBy()) / 2.0))
					.append("<td>").append(escaped(largest.getAccount() + ", step " + largest.getStep() + ", from " + largest.getStart()
						+ (largest.getWhich().isEmpty() ? "" : ", a stop allowed")))
					.append("<br>Judge: <span class=\"route\">").append(escaped(largest.getRouteOfTheJudge())).append("</span><br>v2: <span class=\"route\">")
					.append(escaped(largest.getRouteOfV2())).append("</span></td>").append(isToRead ? cell(whyOf(largest).orElse("Not read yet.")) : "").append("</tr>");
			});
		return table.append("</table>").toString();
	}

	private static String stepsIn(List<JudgeComparison.Compared> cases)
	{
		List<String> steps = cases.stream().map(JudgeComparison.Compared::getStep).distinct().sorted().collect(Collectors.toList());
		String all = escaped(String.join("; ", steps));
		return steps.size() <= STEPS_NAMED_AT_ONCE ? all : "<details><summary>" + steps.size() + " steps</summary>" + all + "</details>";
	}

	private static long countOf(List<JudgeComparison.Compared> cases, Function<JudgeComparison.Compared, String> what)
	{
		return cases.stream().map(what).distinct().count();
	}

	/** For each account, step or verdict: how many cases, and how v2 does in them. */
	private String countsBy(Function<JudgeComparison.Compared, String> what)
	{
		StringBuilder table = new StringBuilder("<table><tr><th></th><th>Cases</th><th>Differences</th><th>v2 quicker</th><th>As quick</th><th>Only v2: the judge says it cannot be done</th><th>No route</th></tr>");
		compared.stream().collect(Collectors.groupingBy(what)).entrySet().stream()
			.sorted(Comparator.comparing((Map.Entry<String, List<JudgeComparison.Compared>> one) -> -count(one.getValue(), JudgeComparison.Compared::isADifference))
				.thenComparing(Map.Entry::getKey))
			.forEach(one -> table.append("<tr>").append(cell(one.getKey())).append(number(one.getValue().size()))
				.append(number(count(one.getValue(), JudgeComparison.Compared::isADifference)))
				.append(number(count(one.getValue(), aCase -> !aCase.isADifference() && aCase.getSlowerBy() < 0)))
				.append(number(count(one.getValue(), aCase -> !aCase.isADifference() && aCase.getSlowerBy() == 0 && aCase.getVerdict().contains(", "))))
				.append(number(count(one.getValue(), aCase -> !aCase.isADifference() && aCase.getVerdict().startsWith(ONLY_V2))))
				.append(number(count(one.getValue(), aCase -> aCase.getVerdict().equals(JudgeComparison.NEITHER)))).append("</tr>"));
		return table.append("</table>").toString();
	}

	private static long count(List<JudgeComparison.Compared> cases, Predicate<JudgeComparison.Compared> which)
	{
		return cases.stream().filter(which).count();
	}

	private static String cell(String text)
	{
		return "<td>" + escaped(text) + "</td>";
	}

	private static String number(Object number)
	{
		return "<td class=\"number\">" + number + "</td>";
	}

	private static String escaped(String text)
	{
		return text.replace("&", "&amp;").replace("<", "&lt;");
	}
}
