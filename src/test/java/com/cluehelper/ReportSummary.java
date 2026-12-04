package com.cluehelper;

import com.cluehelper.campaign.CampaignReplay;
import com.cluehelper.player.Loadouts;
import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.route.PlanInput;
import com.cluehelper.transport.AvailabilityEngine;
import com.cluehelper.transport.CatalogRow;
import com.cluehelper.transport.RowAvailability;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import net.runelite.api.coords.WorldPoint;

/**
 * What a route report no longer prints itself, read back from its replay data: the step, where the player stood, and
 * each teleport landing near the step with whether the player has it or why not. Given the player's "what would have
 * been faster", each catalog row whose name holds those words, with the same verdict.
 */
final class ReportSummary
{
	private static final int NEARBY_TILES = 64;
	private static final int MOST_NEARBY = 40;

	private final AvailabilityEngine named;

	ReportSummary() throws IOException
	{
		Map<Integer, String> names = CampaignReplay.itemNames();
		named = new AvailabilityEngine(Loadouts.runeModel(), id -> names.getOrDefault(id, "item " + id));
	}

	List<String> lines(PlanInput input, String faster)
	{
		List<String> lines = new ArrayList<>();
		PlayerSnapshot player = input.getPlayer();
		lines.add("  step: " + input.getStep().getTier() + " " + input.getStep().getType() + " " + input.getStep().getKey()
			+ ", targets " + input.getStep().getTargets());
		lines.add("  player: " + input.getStart().getTile() + " (" + input.getStart().getKind() + "), " + player.getAccountType()
			+ (player.isMembersWorld() ? ", members world" : ", free-to-play world") + ", " + (player.getSpellbook() == null ? "book unknown"
			: player.getSpellbook().getBook()) + ", bank " + (input.getBanked() == null ? "not counted" : "counted"));
		lines.add("  teleports landing within " + NEARBY_TILES + " tiles:");
		verdicts(input, row -> row.getDestination() != null && distance(row, input) <= NEARBY_TILES).entrySet().stream()
			.limit(MOST_NEARBY).forEach(teleport -> lines.add("    " + teleport.getKey() + ": " + teleport.getValue()));
		if (faster != null && !faster.isBlank())
		{
			lines.add("  rows named like \"" + faster + "\":");
			String wanted = faster.toLowerCase(Locale.ROOT);
			Map<String, String> matched = verdicts(input, row -> row.getName().toLowerCase(Locale.ROOT).contains(wanted));
			if (matched.isEmpty())
			{
				lines.add("    none: not in the catalog under that name");
			}
			matched.forEach((row, verdict) -> lines.add("    " + row + ": " + verdict));
		}
		return lines;
	}

	/** Each matching row by name and category, nearest first, as good as its best row (one per unlock state, say). */
	private Map<String, String> verdicts(PlanInput input, Predicate<CatalogRow> kept)
	{
		Map<String, String> verdicts = new LinkedHashMap<>();
		input.getCatalog().getTeleports().stream().filter(kept)
			.sorted(Comparator.comparingInt(row -> distance(row, input)))
			.forEach(row -> verdicts.merge(row.getName() + " (" + row.getCategory() + ", lands " + distance(row, input) + " tiles away)",
				verdict(row, input), ReportSummary::better));
		return verdicts;
	}

	private String verdict(CatalogRow row, PlanInput input)
	{
		RowAvailability carried = named.judge(row, input.getPlayer(), input.getNowMinutes());
		if (carried.isAvailable())
		{
			return "have";
		}
		if (input.getBanked() != null && named.judge(row, input.getBanked(), input.getNowMinutes()).isAvailable())
		{
			return "in the bank";
		}
		return "missing: " + String.join("; ", carried.getWhyNot());
	}

	private static String better(String first, String second)
	{
		if (first.equals("have") || second.equals("have"))
		{
			return "have";
		}
		return second.equals("in the bank") ? second : first;
	}

	private static int distance(CatalogRow row, PlanInput input)
	{
		WorldPoint to = row.getDestination();
		return to == null ? Integer.MAX_VALUE
			: input.getStep().getTargets().stream().mapToInt(target -> target.distanceTo2D(to)).min().orElse(Integer.MAX_VALUE);
	}
}
