package com.cluehelper.transport;

import com.cluehelper.Tables;
import com.cluehelper.player.*;
import java.util.*;
import java.util.function.IntFunction;
import lombok.*;
import net.runelite.api.Quest;
import net.runelite.api.gameval.ItemID;
import static java.util.stream.Collectors.*;

/**
 * Pure, so it runs on any thread. Spell rows are never filtered by their book: the planner decides which book a
 * route casts from.
 */
@RequiredArgsConstructor
public final class AvailabilityEngine
{
	/** Carried first, so a banked snapshot withdraws only what the player lacks (its bank maps are empty otherwise). */
	private static final List<Container> CARRIED = List.of(Container.INVENTORY, Container.WORN, Container.BANK,
		Container.GROUP_STORAGE);
	/** A carried item can be put on before the teleport, and so can one withdrawn at a bank. */
	private static final List<Container> WEARABLE = List.of(Container.WORN, Container.INVENTORY, Container.BANK,
		Container.GROUP_STORAGE);
	/** Shortest Path lists every charge of an item as its own alternative: glory(1) to glory(t6) is 12. */
	private static final int MAX_ALTERNATIVES_NAMED = 2;
	/** Worn, these turn the player into a penguin, whose side panel has no spellbook tab. */
	private static final Set<Integer> HIDE_SPELLBOOK = Set.of(ItemID.PENG_SUIT_UNWOUND, ItemID.PENG_SUIT_WOUND);
	/** Never a teleport item: a glory that shows as 1704 has no charges. */
	static final Set<Integer> UNCHARGED = Tables.idSet("uncharged");
	/** What makes the plugin see an unlock it learns from play (UnlockMemory), told to a player who has it. */
	private static final Map<String, String> UNLOCK_HINTS = Tables.byKey("unlock hints", Tables.Row::text);

	@Getter
	final RuneModel runes;
	/** Called from any thread. */
	final IntFunction<String> itemNames;
	/** Every row passes with nothing spent: an account with every unlock, each teleport priced as the catalog has it. */
	boolean meetsAll;

	public static AvailabilityEngine meetingAll(RuneModel runes, IntFunction<String> itemNames)
	{
		AvailabilityEngine engine = new AvailabilityEngine(runes, itemNames);
		engine.meetsAll = true;
		return engine;
	}


	/** Also judges a banked snapshot ({@link PlayerSnapshot#getBank()} filled), whose witnesses name what to withdraw. */
	public AvailabilitySet carried(List<CatalogRow> rows, PlayerSnapshot player, long nowMinutes)
	{
		List<RowAvailability> judged = rows.stream().map(row -> judge(row, player, nowMinutes)).collect(toList());
		long validUntil = judged.stream().mapToLong(RowAvailability::getPassesFrom).min().orElse(Long.MAX_VALUE);
		return new AvailabilitySet(player.getVersion(), List.copyOf(judged), validUntil);
	}

	public RowAvailability judge(CatalogRow row, PlayerSnapshot player, long nowMinutes)
	{
		Verdict verdict = new Verdict();
		if (meetsAll)
		{
			return verdict.result(row);
		}
		Requirements req = row.getRequirements();
		if (req.isMembers() && !player.isMembersWorld())
		{
			verdict.no("members world only");
		}
		boolean cast = row.getCategory() == Category.SPELL || row.getCategory() == Category.HOME;
		if (cast && HIDE_SPELLBOOK.stream().anyMatch(player.getWorn()::containsKey))
		{
			verdict.no("the penguin suit hides the spellbook: take it off first");
		}
		if (player.getWildernessLevel() > req.getMaxWildernessLevel())
		{
			verdict.no("above Wilderness level " + req.getMaxWildernessLevel());
		}
		req.getLevels().forEach(need -> checkLevel(need, player, verdict));
		req.getQuests().forEach(quest -> checkQuest(quest, player, verdict));
		req.getVars().forEach(check -> checkVar(check, player, nowMinutes, verdict));
		checkHouse(req.getHouse(), player, verdict);
		req.getPlantedTrees().forEach(patch -> checkPlanted(patch, player, verdict));
		req.getItems().forEach(clause -> checkClause(clause, req.isSpendsCharges(), player, nowMinutes, verdict));
		return verdict.result(row);
	}

	private static void checkLevel(LevelNeed need, PlayerSnapshot player, Verdict verdict)
	{
		if (need.have(player) < need.getLevel())
		{
			verdict.level(need.shortfall(player));
		}
	}

	private static void checkQuest(Quest quest, PlayerSnapshot player, Verdict verdict)
	{
		if (!player.isQuestsRead())
		{
			verdict.no("quests not read yet");
		}
		else if (!player.finished(quest))
		{
			verdict.quest(quest.getName());
		}
	}

	private static void checkHouse(HouseNeed need, PlayerSnapshot player, Verdict verdict)
	{
		if (need == null)
		{
			return;
		}
		HouseState house = player.getHouse();
		boolean built = need.getKind() == HouseNeed.Kind.NEXUS ? house.getNexusKeys().contains(need.getIds().get(0))
			: house.hasAny(need.getIds());
		if (!built)
		{
			verdict.no(need.describe() + " not known in your house");
		}
	}

	/** Unknown counts as unavailable: a tree never seen grown may be dead or not planted. */
	private static void checkPlanted(String patch, PlayerSnapshot player, Verdict verdict)
	{
		if (!player.getPlantedTrees().contains(patch))
		{
			verdict.no("spirit tree at " + patch + " not seen grown");
		}
	}

	private static void checkVar(VarCheck check, PlayerSnapshot player, long nowMinutes, Verdict verdict)
	{
		Integer value = value(check, player);
		if (value == null)
		{
			if (player.getUnknownVars() == PlayerSnapshot.UnknownVars.FAIL)
			{
				verdict.no(check.describe());
			}
			else if (player.getUnknownVars() == PlayerSnapshot.UnknownVars.UNREAD)
			{
				verdict.no(check.describe() + ": not read");
			}
			return;
		}
		if (!check.test(value, nowMinutes))
		{
			verdict.no(check.whyNot(value, nowMinutes));
			verdict.passesFrom = Math.min(verdict.passesFrom, check.passesFrom(value));
		}
	}

	private void checkClause(ItemClause clause, boolean spendsCharges, PlayerSnapshot player, long nowMinutes, Verdict verdict)
	{
		if (isWaived(clause, player, nowMinutes))
		{
			return;
		}
		List<String> shortfalls = new ArrayList<>();
		String unread = null;
		Paid best = null;
		for (ItemClause.Branch branch : clause.getBranches())
		{
			Paid paid = pay(branch, clause.isMustBeWorn(), spendsCharges, player, nowMinutes);
			if (paid.witness != null)
			{
				best = best == null || preferred(paid, best, spendsCharges, player) ? paid : best;
				continue;
			}
			if (paid.unread != null)
			{
				unread = paid.unread;
			}
			else
			{
				shortfalls.add(paid.shortfall);
			}
		}
		if (best != null)
		{
			verdict.witness.addAll(best.witness);
		}
		else if (unread != null)
		{
			List<String> ways = new ArrayList<>(shortfalls);
			ways.add(unread);
			verdict.item(ways);
		}
		else
		{
			List<String> ways = shortfalls.size() <= MAX_ALTERNATIVES_NAMED ? shortfalls
				: List.of(shortfalls.get(0), "one of " + (shortfalls.size() - 1) + " other variants");
			verdict.item(ways);
		}
	}

	/** Fewest known charges wins, so partly charged items get used up first; ties keep the catalog's order. */
	private static boolean preferred(Paid a, Paid b, boolean spendsCharges, PlayerSnapshot player)
	{
		int bankA = fromStorage(a.witness);
		int bankB = fromStorage(b.witness);
		if (bankA != bankB)
		{
			return bankA < bankB;
		}
		return spendsCharges && knownCharges(a.witness, player) < knownCharges(b.witness, player);
	}

	private static int fromStorage(List<ItemUse> witness)
	{
		return (int) witness.stream().filter(use -> use.getContainer().isStored()).count();
	}

	/** Unknown counts as more than any known total. */
	private static int knownCharges(List<ItemUse> witness, PlayerSnapshot player)
	{
		int total = 0;
		for (ItemUse use : witness)
		{
			Charge charge = player.getCharges().get(use.getItemId());
			if (charge == null || charge.getCharges() < 0)
			{
				return Integer.MAX_VALUE;
			}
			total += charge.getCharges();
		}
		return total;
	}

	private Paid pay(ItemClause.Branch branch, boolean mustBeWorn, boolean spendsCharges, PlayerSnapshot player, long nowMinutes)
	{
		if (branch.isQuest())
		{
			return !player.isQuestsRead() ? Paid.unread("quests not read yet")
				: player.finished(branch.getQuest()) ? Paid.with(List.of()) : Paid.missing(branch.getQuest().getName() + " (quest)");
		}
		if (branch.isVar())
		{
			Integer value = value(branch.getVar(), player);
			return value == null ? Paid.unread(branch.getVar().describe() + ": not read")
				: branch.getVar().test(value, nowMinutes) ? Paid.with(List.of()) : Paid.missing(branch.getVar().describe());
		}
		if (branch.isUnlock())
		{
			return player.getUnlocks().contains(branch.getUnlock()) ? Paid.with(List.of())
				: Paid.unread("the " + branch.getUnlock().toLowerCase(Locale.ROOT).replace('_', ' ') + " unlock ("
				+ UNLOCK_HINTS.getOrDefault(branch.getUnlock(), "not seen yet") + ")");
		}
		List<Integer> ids = branch.getIds();
		if (ids.size() == 1 && runes.isRune(ids.get(0)) && !mustBeWorn)
		{
			RuneModel.Supply supply = runes.supply(ids.get(0), branch.getQuantity(), player);
			return supply.isEnough() ? Paid.with(supply.getWitness())
				: Paid.missing(runes.shortfall(ids.get(0), branch.getQuantity(), supply.getHave()));
		}
		return payWithItems(branch, mustBeWorn, spendsCharges, player);
	}

	/** Takes the branch's quantity from the worn or carried items, skipping any with no charges left when it spends them. */
	private Paid payWithItems(ItemClause.Branch branch, boolean mustBeWorn, boolean spendsCharges, PlayerSnapshot player)
	{
		List<Integer> ids = branch.getIds();
		List<ItemUse> used = new ArrayList<>();
		boolean emptied = false;
		int have = 0;
		for (Container container : mustBeWorn ? WEARABLE : CARRIED)
		{
			for (int id : ids)
			{
				int count = UNCHARGED.contains(id) ? 0 : player.count(container, id);
				if (count == 0 || have >= branch.getQuantity())
				{
					continue;
				}
				Charge charge = player.getCharges().get(id);
				if (spendsCharges && charge != null && charge.getCharges() <= 0)
				{
					emptied = true;
					continue;
				}
				int take = Math.min(count, branch.getQuantity() - have);
				used.add(new ItemUse(container, id, take));
				have += take;
			}
		}
		if (have >= branch.getQuantity())
		{
			return Paid.with(used);
		}
		String what = itemNames.apply(ids.get(0)) + (ids.size() > 1 ? " (any of " + ids.size() + ")" : "");
		return Paid.missing("needs " + (branch.getQuantity() > 1 ? branch.getQuantity() + " x " : "") + what
			+ (emptied ? ", no charges left" : ""));
	}

	/** Whether the player does without the clause's items: the Lumbridge elite diary for a fairy ring's staff. */
	public static boolean isWaived(ItemClause clause, PlayerSnapshot player, long nowMinutes)
	{
		return clause.getWaivedBy() != null && passes(clause.getWaivedBy(), player, nowMinutes);
	}

	private static boolean passes(VarCheck check, PlayerSnapshot player, long nowMinutes)
	{
		Integer value = value(check, player);
		if (value == null)
		{
			return player.getUnknownVars() == PlayerSnapshot.UnknownVars.PASS;
		}
		return check.test(value, nowMinutes);
	}

	/** Null when the snapshot didn't read the var. */
	private static Integer value(VarCheck check, PlayerSnapshot player)
	{
		return check.getKind() == VarCheck.Kind.VARBIT ? player.varbit(check.getId()) : player.varp(check.getId());
	}

	@AllArgsConstructor(access = AccessLevel.PRIVATE)
	private static final class Paid
	{
		final List<ItemUse> witness;
		final String shortfall;
		final String unread;

		static Paid with(List<ItemUse> witness)
		{
			return new Paid(witness, null, null);
		}

		static Paid missing(String shortfall)
		{
			return new Paid(null, shortfall, null);
		}

		static Paid unread(String what)
		{
			return new Paid(null, null, what);
		}
	}

	private static final class Verdict
	{
		final List<String> whyNot = new ArrayList<>();
		final List<List<String>> missingItems = new ArrayList<>();
		final List<String> missingLevels = new ArrayList<>();
		final List<String> missingQuests = new ArrayList<>();
		final List<String> otherReasons = new ArrayList<>();
		final List<ItemUse> witness = new ArrayList<>();
		long passesFrom = Long.MAX_VALUE;

		void no(String reason)
		{
			whyNot.add(reason);
			otherReasons.add(reason);
		}

		void item(List<String> ways)
		{
			whyNot.add(String.join(" or ", ways));
			missingItems.add(List.copyOf(ways));
		}

		void level(String shortBy)
		{
			whyNot.add("needs " + shortBy);
			missingLevels.add(shortBy);
		}

		void quest(String name)
		{
			whyNot.add(name + " not finished");
			missingQuests.add(name);
		}

		RowAvailability result(CatalogRow row)
		{
			boolean available = whyNot.isEmpty();
			return new RowAvailability(row, available, available ? List.copyOf(witness) : List.of(),
				List.copyOf(whyNot), List.copyOf(missingItems), List.copyOf(missingLevels), List.copyOf(missingQuests),
				List.copyOf(otherReasons), passesFrom);
		}
	}
}
