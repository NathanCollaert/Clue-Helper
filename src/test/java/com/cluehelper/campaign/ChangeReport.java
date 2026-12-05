package com.cluehelper.campaign;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.Value;

/**
 * The golden test's report on the steps whose outcome changed: {@code changed.txt}, which the campaign reads to put
 * route changes back in the queue and {@code acceptTickChanges} reads to take tick-only ones, and {@code changed.html},
 * the same steps side by side, grouped by what changed, the largest route group first, and {@code changed.md}, the
 * same groups named by each step's tier, type and clue text.
 */
final class ChangeReport
{
	private static final String TICKS_ONLY = "Ticks only";
	private static final String GUIDE_ONLY = "Guide lines only";
	private static final String TARGETS_ONLY = "Outlines and clicks only";
	private static final String FAILED = "Replay failed: ";
	private static final String FIRST_LEG_END = " → ";
	private static final String ROUTE = "Route: ";
	private static final String ROUTE_CHANGED = "Route changed";

	@Value
	static class Changed
	{
		Path file;
		CampaignRecording recording;
		Outcome now;
		Outcome.Change change;
	}

	private ChangeReport()
	{
	}

	static void write(List<Changed> changed) throws IOException
	{
		Files.createDirectories(CampaignFiles.CHANGED.getParent());
		List<String> lines = changed.stream()
			.map(step -> kind(step.getChange()) + "\t" + step.getRecording().key + "\t" + step.getFile() + "\t" + step.getNow().fingerprint())
			.collect(Collectors.toList());
		Files.write(CampaignFiles.CHANGED, lines, StandardCharsets.UTF_8);
		Files.write(CampaignFiles.CHANGED_PAGE, page(changed).getBytes(StandardCharsets.UTF_8));
		Files.write(CampaignFiles.CHANGED_SUMMARY, summary(changed).getBytes(StandardCharsets.UTF_8));
	}

	/** The page's groups with every route change in one, each step named as a player reads it. */
	private static String summary(List<Changed> changed)
	{
		Map<String, List<Changed>> groups = new LinkedHashMap<>();
		changed.forEach(step -> groups.computeIfAbsent(summaryGroup(step), g -> new ArrayList<>()).add(step));
		return groups.entrySet().stream()
			.sorted(Comparator.comparingInt(group -> rank(group.getKey())))
			.map(group -> summarySection(group.getKey(), group.getValue()))
			.collect(Collectors.joining("\n"));
	}

	private static String summaryGroup(Changed step)
	{
		String group = group(step);
		return group.startsWith(ROUTE) ? ROUTE_CHANGED : group;
	}

	private static String summarySection(String group, List<Changed> steps)
	{
		StringBuilder section = new StringBuilder("**" + group + " (" + steps.size() + ")**: " + remedy(group, steps.get(0)) + "\n\n");
		steps.forEach(step -> section.append("- ").append(readable(step.getRecording())).append("\n"));
		return section.toString();
	}

	private static String readable(CampaignRecording recording)
	{
		String tier = recording.tier.substring(0, 1).toUpperCase(Locale.ROOT) + recording.tier.substring(1);
		return tier + " " + recording.type + ": " + (recording.text == null ? recording.key : recording.text);
	}

	private static String page(List<Changed> changed)
	{
		Map<String, List<Changed>> groups = new LinkedHashMap<>();
		changed.forEach(step -> groups.computeIfAbsent(group(step), g -> new ArrayList<>()).add(step));
		List<Map.Entry<String, List<Changed>>> ordered = new ArrayList<>(groups.entrySet());
		ordered.sort(Comparator.comparingInt((Map.Entry<String, List<Changed>> group) -> rank(group.getKey()))
			.thenComparing(group -> -group.getValue().size()));
		StringBuilder html = new StringBuilder("<!doctype html><meta charset='utf-8'><title>Campaign changes</title><style>"
			+ "body{font:13px sans-serif;margin:16px}table{border-collapse:collapse;width:100%;margin-bottom:24px}"
			+ "td{border:1px solid #ccc;padding:4px;vertical-align:top;font-family:monospace;white-space:pre-wrap}"
			+ ".diff{background:#ffd7d7}.key{font-weight:bold}</style>");
		html.append("<h1>").append(changed.size()).append(" changed steps</h1>");
		if (changed.isEmpty())
		{
			html.append("<p>Every finished step replays its signed-off outcome.</p>");
		}
		for (Map.Entry<String, List<Changed>> group : ordered)
		{
			html.append("<h2>").append(escape(group.getKey())).append(" (").append(group.getValue().size()).append(")</h2>");
			html.append("<p>").append(escape(remedy(group.getKey(), group.getValue().get(0)))).append("</p>");
			html.append("<table><tr><th>Step</th><th>Signed off</th><th>Now</th></tr>");
			group.getValue().forEach(step -> html.append(row(step)));
			html.append("</table>");
		}
		return html.toString();
	}

	/** How {@code changed.txt} names a change, which the campaign and {@code acceptTickChanges} read. */
	static String kind(Outcome.Change change)
	{
		return change.name().toLowerCase(Locale.ROOT);
	}

	private static String remedy(String group, Changed first)
	{
		if (group.startsWith(FAILED))
		{
			return "A tape or harness problem, not a route change. Find the cause with gradlew campaignReplay -Pfile=" + first.getFile()
				+ "; if the tape lacks a read the planner now makes, play the steps again in the campaign.";
		}
		switch (group)
		{
			case TICKS_ONLY:
				return "Same route and guide. After reading them: gradlew acceptTickChanges";
			case TARGETS_ONLY:
				return "Same route and guide lines. If the outlines and clicks are right: gradlew acceptTickChanges -Ptargets; else play them again.";
			case GUIDE_ONLY:
				return "Same route. If only the wording changed: gradlew acceptTickChanges -Pwording; else play them again.";
			default:
				return "The route changed. If it is right from the recorded start: gradlew acceptTickChanges -Proutes; else the campaign puts these steps back in its queue to play again.";
		}
	}

	private static String group(Changed step)
	{
		if (step.getChange() == Outcome.Change.FAILED)
		{
			return FAILED + step.getNow().failedWhere().substring("replay failed: ".length());
		}
		if (step.getChange() == Outcome.Change.TICKS)
		{
			return TICKS_ONLY;
		}
		if (step.getChange() == Outcome.Change.TARGETS)
		{
			return TARGETS_ONLY;
		}
		Outcome before = step.getRecording().expected;
		Outcome now = step.getNow();
		if (before.getRoute().equals(now.getRoute()))
		{
			return GUIDE_ONLY;
		}
		return ROUTE + firstLeg(before) + FIRST_LEG_END + firstLeg(now);
	}

	/** Failed replays first, then route changes, guide-only changes, outline-only ones and tick-only ones. */
	private static int rank(String group)
	{
		return group.startsWith(FAILED) ? -1 : group.equals(TICKS_ONLY) ? 3 : group.equals(TARGETS_ONLY) ? 2 : group.equals(GUIDE_ONLY) ? 1 : 0;
	}

	private static String firstLeg(Outcome outcome)
	{
		String best = outcome.getRoute().isEmpty() ? "" : outcome.getRoute().get(0);
		int legs = best.indexOf(": ");
		String route = legs < 0 ? best : best.substring(legs + 2);
		int end = route.indexOf(FIRST_LEG_END);
		return "[" + (end < 0 ? route : route.substring(0, end)) + "]";
	}

	private static String row(Changed step)
	{
		Outcome before = step.getRecording().expected;
		Outcome now = step.getNow();
		return "<tr><td class='key'>" + escape(step.getRecording().tier + "\n" + step.getRecording().key) + "</td><td>"
			+ lines(before, now) + "</td><td>" + lines(now, before) + "</td></tr>";
	}

	private static String lines(Outcome shown, Outcome other)
	{
		StringBuilder cell = new StringBuilder();
		appendLines(cell, shown.getRoute(), other.getRoute());
		cell.append("\n");
		appendLines(cell, shown.getGuide(), other.getGuide());
		if (shown.getTargets() != null && other.getTargets() != null)
		{
			cell.append("\n");
			appendLines(cell, shown.getTargets(), other.getTargets());
		}
		return cell.toString();
	}

	private static void appendLines(StringBuilder cell, List<String> shown, List<String> other)
	{
		for (int i = 0; i < shown.size(); i++)
		{
			boolean same = i < other.size() && other.get(i).equals(shown.get(i));
			cell.append(same ? "" : "<span class='diff'>").append(escape(shown.get(i))).append(same ? "" : "</span>").append("\n");
		}
	}

	private static String escape(String text)
	{
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}
}
