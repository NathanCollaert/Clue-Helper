package com.cluehelper.route;

import com.cluehelper.memory.StashMemory;
import com.cluehelper.player.*;
import java.util.*;
import lombok.*;
import net.runelite.api.Item;
import net.runelite.client.plugins.cluescrolls.clues.item.ItemRequirement;
import static java.util.stream.Collectors.*;

/**
 * Each need is core's own {@link ItemRequirement}, tested through {@code fulfilledBy}; only our own
 * {@link AlternativeRequirement} and {@link GearRequirement} are taken apart, for their other ways and gear picks. Built
 * on the client thread; judging is pure.
 */
@Value
@Builder(toBuilder = true)
public class RequiredItems
{
	public static final RequiredItems NONE = RequiredItems.builder().build();

	@Builder.Default
	List<Need> needs = List.of();
	@Builder.Default
	StashMemory.State stash = StashMemory.State.NONE;
	/** The planner doesn't route to the tool leprechaun, it only notes it. */
	boolean spadeAtLeprechaun;
	/** Rune staves, of which only one can be wielded: a withdraw takes one at most (water and earth by one mud staff). */
	@Builder.Default
	Set<Integer> staves = Set.of();
	/** Of items that meet the same needs, these are the ones kept for the withdraw (a tinderbox over a bow). */
	@Builder.Default
	Set<Integer> preferred = Set.of();

	@Value
	public static class Need
	{
		String name;
		ItemRequirement requirement;
		boolean stepItem;
	}

	@Value
	@AllArgsConstructor(access = AccessLevel.PRIVATE)
	public static class Verdict
	{
		private static final Verdict MET = new Verdict(true, true, List.of(), List.of(), Map.of());

		/** A STASH known to be filled counts as carried. */
		boolean carried;
		/** Met with the bank added. */
		boolean banked;
		List<ItemUse> withdraw;
		List<Need> missing;
		/** For a missing need with another way to it: the parts of that way also missing. */
		Map<Need, List<String>> missingParts;

		/** Not met even with the bank: these needs are owned nowhere. */
		static Verdict missing(List<Need> missing, Map<Need, List<String>> missingParts)
		{
			return new Verdict(false, false, List.of(), missing, missingParts);
		}

		/** Met once these are withdrawn at a bank stop. */
		static Verdict fromBank(List<ItemUse> withdraw)
		{
			return new Verdict(false, true, withdraw, List.of(), Map.of());
		}

		/** Met only with a bank stop. */
		public boolean isFromBank()
		{
			return !carried && banked;
		}
	}

	Verdict judge(PlayerSnapshot player, PlayerSnapshot banked)
	{
		List<Need> open = needs.stream().filter(need -> !(need.stepItem && stash == StashMemory.State.FILLED)).collect(toList());
		if (open.isEmpty())
		{
			return Verdict.MET;
		}
		Map<Integer, Integer> carried = player.carriedItems();
		if (allMet(open, carried))
		{
			return Verdict.MET;
		}
		Set<Integer> leftBehind = banked == null ? Set.of() : leftBehind(open, banked);
		Map<Integer, Integer> all = banked == null ? carried : everything(carried, banked, leftBehind);
		if (banked == null || !allMet(open, all))
		{
			Item[] owned = PlayerSnapshot.items(all);
			List<Need> missing = open.stream().filter(need -> !need.requirement.fulfilledBy(owned)).collect(toList());
			Map<Need, List<String>> parts = missing.stream().filter(need -> need.requirement instanceof AlternativeRequirement)
				.collect(toMap(need -> need, need -> ((AlternativeRequirement) need.requirement).missingParts(owned)));
			return Verdict.missing(missing, parts);
		}
		return Verdict.fromBank(withOneStaff(open, player, carried, banked, leftBehind));
	}

	/** The banked items no need may take: core's item where it is made there (black d'hide, which Entrana turns away). */
	private static Set<Integer> leftBehind(List<Need> open, PlayerSnapshot banked)
	{
		return banked.storedIds().stream().filter(id -> open.stream().anyMatch(need -> need.requirement instanceof AlternativeRequirement
			&& ((AlternativeRequirement) need.requirement).leftBehind(id))).collect(toSet());
	}

	/**
	 * The fewest items to withdraw with at most one staff among them and the carried ones, when there is such a set; else
	 * the fewest at all. A staff already carried (taken a moment ago) is the one: no other is added.
	 */
	private List<ItemUse> withOneStaff(List<Need> open, PlayerSnapshot player, Map<Integer, Integer> carried, PlayerSnapshot banked,
		Set<Integer> leftBehind)
	{
		Set<Integer> held = carried.keySet().stream().filter(staves::contains).collect(toSet());
		if (!held.isEmpty())
		{
			List<ItemUse> withHeld = minimalWithdraw(open, player, carried, banked, preferred, stavesBut(held, leftBehind));
			if (allMet(open, with(carried, withHeld)))
			{
				return withHeld;
			}
		}
		List<ItemUse> fewest = minimalWithdraw(open, player, carried, banked, preferred, leftBehind);
		List<Integer> picked = fewest.stream().map(ItemUse::getItemId).filter(staves::contains).collect(toList());
		if (picked.size() <= 1)
		{
			return fewest;
		}
		List<ItemUse> best = null;
		for (int kept : picked)
		{
			List<ItemUse> withdraw = minimalWithdraw(open, player, carried, banked, preferred, stavesBut(Set.of(kept), leftBehind));
			if (allMet(open, with(carried, withdraw)) && (best == null || withdraw.size() < best.size()))
			{
				best = withdraw;
			}
		}
		return best != null ? best : fewest;
	}

	private Set<Integer> stavesBut(Set<Integer> kept, Set<Integer> leftBehind)
	{
		Set<Integer> left = staves.stream().filter(staff -> !kept.contains(staff)).collect(toSet());
		left.addAll(leftBehind);
		return left;
	}

	/**
	 * Drops what isn't needed, trying the gear picker's own picks last so they are the ones kept, and before them the items
	 * meeting the most needs alone: a made item (a net trap, an unfinished potion) is kept over its parts. The
	 * {@code left} items stay in the bank.
	 */
	private static List<ItemUse> minimalWithdraw(List<Need> open, PlayerSnapshot player, Map<Integer, Integer> carried,
		PlayerSnapshot banked, Set<Integer> preferred, Set<Integer> left)
	{
		List<ItemUse> candidates = new ArrayList<>();
		addCandidates(open, Container.BANK, banked.getBank(), candidates);
		addCandidates(open, Container.GROUP_STORAGE, banked.getGroupStorage(), candidates);
		if (!allMet(open, with(carried, candidates)))
		{
			candidates.clear();
			banked.getBank().forEach((id, qty) -> candidates.add(new ItemUse(Container.BANK, id, qty)));
			banked.getGroupStorage().forEach((id, qty) -> candidates.add(new ItemUse(Container.GROUP_STORAGE, id, qty)));
		}
		candidates.removeIf(candidate -> left.contains(candidate.getItemId()));
		Set<Integer> picked = gearPicks(open, player, banked);
		candidates.sort(Comparator.comparing((ItemUse candidate) -> picked.contains(candidate.getItemId()))
			.thenComparingLong(candidate -> needsMetAlone(open, candidate.getItemId())));
		List<ItemUse> kept = new ArrayList<>(candidates);
		for (ItemUse candidate : candidates)
		{
			kept.remove(candidate);
			if (!allMet(open, with(carried, kept)))
			{
				kept.add(candidate);
			}
		}
		return List.copyOf(preferring(open, carried, preferred, candidates, kept));
	}

	/** Each kept item swapped, where the needs stay met, for a preferred candidate not kept (a tinderbox for a bow). */
	private static List<ItemUse> preferring(List<Need> open, Map<Integer, Integer> carried, Set<Integer> preferred,
		List<ItemUse> candidates, List<ItemUse> kept)
	{
		List<ItemUse> swapped = new ArrayList<>(kept);
		for (ItemUse unpreferred : kept)
		{
			for (ItemUse wanted : candidates)
			{
				List<ItemUse> trial = new ArrayList<>(swapped);
				if (!preferred.contains(unpreferred.getItemId()) && preferred.contains(wanted.getItemId()) && !swapped.contains(wanted)
					&& trial.contains(unpreferred))
				{
					trial.set(trial.indexOf(unpreferred), wanted);
					if (allMet(open, with(carried, trial)))
					{
						swapped = trial;
					}
				}
			}
		}
		return swapped;
	}

	private static long needsMetAlone(List<Need> open, int itemId)
	{
		return open.stream().filter(need -> need.requirement instanceof AlternativeRequirement
			? ((AlternativeRequirement) need.requirement).wholeBy(itemId) : need.requirement.fulfilledBy(itemId)).count();
	}

	private static Set<Integer> gearPicks(List<Need> open, PlayerSnapshot player, PlayerSnapshot banked)
	{
		Set<Integer> stored = banked.storedIds();
		Set<Integer> picked = new HashSet<>();
		for (Need need : open)
		{
			if (need.requirement instanceof GearRequirement)
			{
				((GearRequirement) need.requirement).choose(player.getWorn().keySet(), player.getInventory().keySet(), stored)
					.ifPresent(choice -> picked.addAll(choice.getWithdraw()));
			}
		}
		return picked;
	}

	private static void addCandidates(List<Need> open, Container container, Map<Integer, Integer> stored, List<ItemUse> out)
	{
		stored.entrySet().stream()
			.filter(e -> open.stream().anyMatch(need -> need.requirement.fulfilledBy(e.getKey())))
			.sorted(Map.Entry.comparingByKey())
			.forEach(e -> out.add(new ItemUse(container, e.getKey(), e.getValue())));
	}

	private static boolean allMet(List<Need> open, Map<Integer, Integer> items)
	{
		Item[] array = PlayerSnapshot.items(items);
		return open.stream().allMatch(need -> need.requirement.fulfilledBy(array));
	}

	private static Map<Integer, Integer> everything(Map<Integer, Integer> carried, PlayerSnapshot banked, Set<Integer> leftBehind)
	{
		Map<Integer, Integer> items = new LinkedHashMap<>(carried);
		banked.storedItems().entrySet().stream().filter(stored -> !leftBehind.contains(stored.getKey()))
			.forEach(stored -> items.merge(stored.getKey(), stored.getValue(), Integer::sum));
		return items;
	}

	private static Map<Integer, Integer> with(Map<Integer, Integer> carried, List<ItemUse> withdrawn)
	{
		Map<Integer, Integer> items = new LinkedHashMap<>(carried);
		withdrawn.forEach(use -> items.merge(use.getItemId(), use.getQuantity(), Integer::sum));
		return items;
	}

}
