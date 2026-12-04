package com.cluehelper.campaign;

import com.cluehelper.route.Plan;
import com.cluehelper.route.PlanInput;
import com.cluehelper.route.RouteText;
import com.cluehelper.step.SubStep;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/** What a step's first plan showed: the route as golden lines, the guide's sub-steps, and what each one outlines. */
@Value
public class Outcome
{
	/** The tick counts in a route line: {@code 20t}, {@code (rank 21)}, {@code walk 14}, {@code walk south 3}. */
	private static final Pattern TICKS = Pattern.compile("\\b\\d+t\\b|(?<=\\(rank )\\d+(?=\\))|(?<=walk )\\d+|(?<=walk south )\\d+");

	/** A route line's ranking note, which only says how rank and ticks differ, so its showing up is no route change. */
	private static final Pattern RANK_NOTE = Pattern.compile(" \\(rank \\d+\\)");

	/** The best route's tick count: {@code best 26t: walk 26}. */
	private static final Pattern BEST_TICKS = Pattern.compile("^best (\\d+)t");

	private static final String NOTE = "note ";
	private static final String FAILED = "replay failed: ";
	/** Between where a replay failed and its message, so failures group by where they happened. */
	private static final String FAILED_MESSAGE = " | ";

	List<String> route;
	List<String> guide;
	/** Per guide line, what it outlines and clicks; null in a recording made before these were kept. */
	List<String> targets;

	public enum Change
	{
		NONE,
		/** The same route and guide; only tick counts moved. */
		TICKS,
		/** The same route and guide lines; what a line outlines or clicks changed. */
		TARGETS,
		ROUTE,
		/** The replay threw: a tape or harness problem, not a route the planner chose. */
		FAILED
	}

	static Outcome of(PlanInput input, Plan plan, List<SubStep> guide)
	{
		List<String> route = new ArrayList<>();
		route.add("best " + RouteText.describe(input, plan.getBest()));
		if (plan.getNote() != null)
		{
			route.add(NOTE + plan.getNote());
		}
		if (plan.getDanger() != null)
		{
			route.add("danger " + plan.getDanger());
		}
		plan.getRequirementNotes().forEach(note -> route.add("needs " + note));
		return new Outcome(List.copyOf(route), guideLines(guide), targetLines(guide));
	}

	/** A replay that threw, by the exception and the plugin or harness method it was thrown from. */
	static Outcome failed(RuntimeException e)
	{
		String at = Arrays.stream(e.getStackTrace()).filter(frame -> frame.getClassName().startsWith("com.cluehelper."))
			.findFirst().map(frame -> " at " + frame.getClassName().substring(frame.getClassName().lastIndexOf('.') + 1) + "." + frame.getMethodName())
			.orElse("");
		return new Outcome(List.of(FAILED + e.getClass().getSimpleName() + at + FAILED_MESSAGE + e.getMessage()), List.of(), List.of());
	}

	boolean isFailed()
	{
		return route.size() == 1 && route.get(0).startsWith(FAILED);
	}

	/** Where a failed replay threw, without the message, which names the step's own items and ticks. */
	String failedWhere()
	{
		String line = route.get(0);
		int message = line.indexOf(FAILED_MESSAGE);
		return message < 0 ? line : line.substring(0, message);
	}

	/** Changes whenever any line does: the report and the accept compare it to take only what was read. */
	String fingerprint()
	{
		return Integer.toHexString(String.join("\n", route).hashCode() * 31 * 31 + String.join("\n", guide).hashCode() * 31
			+ (targets == null ? 0 : String.join("\n", targets).hashCode()));
	}

	/** The best route's ticks, or -1 when there is none. */
	int bestTicks()
	{
		Matcher best = route.isEmpty() ? null : BEST_TICKS.matcher(route.get(0));
		return best != null && best.find() ? Integer.parseInt(best.group(1)) : -1;
	}

	public static List<String> guideLines(List<SubStep> guide)
	{
		return guide.stream().map(step -> step.getKind() + ": " + step.getText() + (step.getDetail() == null ? "" : " (" + step.getDetail() + ")"))
			.collect(Collectors.toList());
	}

	/**
	 * Each sub-step's objects, NPCs, option, tab, tiles, items, way in, teleport row, book, exit, the lines it shows and
	 * what it asks to wear, as the overlays and the box take them.
	 */
	public static List<String> targetLines(List<SubStep> guide)
	{
		return guide.stream().map(Outcome::targets).collect(Collectors.toList());
	}

	private static String targets(SubStep step)
	{
		List<String> parts = new ArrayList<>();
		addIds(parts, "objects", step.getObjectIds());
		addIds(parts, "npcs", step.getNpcIds());
		addIds(parts, "npc names", step.getNpcNames());
		addText(parts, "option", step.getOption());
		addText(parts, "tab", step.getTab() == SubStep.Tab.NONE ? null : step.getTab().name());
		addText(parts, "to", tile(step.getWaypoint()));
		addText(parts, "goal", step.getGoal() == null ? null : tile(step.getGoal()) + " r" + step.getRadius());
		addIds(parts, "act items", step.getActItems());
		addIds(parts, "bank items", step.getBankItems());
		addIds(parts, "held when done", step.getHeldWhenDone());
		addText(parts, "row", step.getRow() == null ? null : step.getRow().getName() + " " + step.getRow().getClicks());
		addText(parts, "way in", step.getWayIn() == null ? null : step.getWayIn().getObject() + " " + step.getWayIn().getOption());
		addText(parts, "stage", step.getStage() == null ? null : step.getStage().getKind() + " at " + step.getStage().getTiles().size());
		addText(parts, "track", step.getTrack());
		addText(parts, "book", step.getBook() == null ? null : step.getBook().name());
		addText(parts, "change", step.getChange() == null ? null : step.getChange().getName());
		addText(parts, "exit", step.getExit() == null ? null : step.getExit().getObjectId() + " " + step.getExit().getOption());
		addText(parts, "act option", step.getActOption());
		addText(parts, "fights", step.isFights() ? "yes" : null);
		addIds(parts, "withdraw lines", step.getItems());
		addIds(parts, "wear", step.getWornNeeds());
		addText(parts, "done", step.getDone().name());
		return String.join("; ", parts);
	}

	private static void addIds(List<String> parts, String name, Collection<?> ids)
	{
		if (!ids.isEmpty())
		{
			parts.add(name + " " + ids.stream().map(String::valueOf).sorted().collect(Collectors.toList()));
		}
	}

	private static void addText(List<String> parts, String name, String value)
	{
		if (value != null)
		{
			parts.add(name + " " + value);
		}
	}

	private static String tile(WorldPoint tile)
	{
		return tile == null ? null : tile.getX() + "," + tile.getY() + "," + tile.getPlane();
	}

	/** How {@code now} differs from this, the signed-off outcome; targets count only once the recording has them. */
	Change changeTo(Outcome now)
	{
		if (now.isFailed())
		{
			return Change.FAILED;
		}
		boolean sameLines = guide.equals(now.guide) && withoutTicks(route).equals(withoutTicks(now.route));
		boolean sameTargets = targets == null || targets.equals(now.targets);
		if (sameLines && sameTargets)
		{
			return route.equals(now.route) ? Change.NONE : Change.TICKS;
		}
		return sameLines ? Change.TARGETS : Change.ROUTE;
	}

	/**
	 * The same route, tick counts aside, and the same sub-steps, kinds and targets: only what the guide's lines or the
	 * box's note say differs.
	 */
	boolean isRewordingOf(Outcome now)
	{
		return withoutTicks(withoutNote(route)).equals(withoutTicks(withoutNote(now.route))) && kinds(guide).equals(kinds(now.guide))
			&& (targets == null || targets.equals(now.targets));
	}

	private static List<String> withoutNote(List<String> route)
	{
		return route.stream().filter(line -> !line.startsWith(NOTE)).collect(Collectors.toList());
	}

	private static List<String> kinds(List<String> guide)
	{
		return guide.stream().map(line -> line.substring(0, Math.max(0, line.indexOf(':')))).collect(Collectors.toList());
	}

	private static List<String> withoutTicks(List<String> lines)
	{
		return lines.stream().map(line -> TICKS.matcher(RANK_NOTE.matcher(line).replaceAll("")).replaceAll("#")).collect(Collectors.toList());
	}
}
