package com.cluehelper.ui;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.StepGuide;
import com.cluehelper.memory.BankMemory;
import java.util.*;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.plugins.banktags.*;
import net.runelite.client.plugins.banktags.tabs.*;
import static java.util.stream.Collectors.*;

/**
 * Opens a Bank Tags tab holding only the items the current sub-step withdraws. A withdrawn item stays in the tab's
 * layout for the rest of the bank visit, where Bank Tags draws it as a placeholder, so the others don't shift. The
 * layout is saved only while the tab is open. The tab opens again only when an item joins it, so a tab the player
 * picks themselves stays open. Client thread.
 */
@Singleton
public class WithdrawTab
{
	private static final String TAG = "clue helper";

	@Inject
	Client client;
	@Inject
	StepGuide guide;
	@Inject
	ClueHelperConfig config;
	@Inject
	BankTagsService bankTags;
	@Inject
	TagManager tagManager;
	@Inject
	LayoutManager layoutManager;
	@Inject
	ClientThread clientThread;
	@Inject
	BankMemory bankMemory;

	/** In the order they joined, which is their place in the layout. */
	List<Integer> shownItems = List.of();
	/** The bank's init script has run: a tab opened before then would run a script inside it. */
	boolean bankInitialised;
	/**
	 * The tag the player had open when ours opened over it, reopened when ours closes; null for the main bank. Kept over a
	 * bank closed with ours open, which Bank Tags then remembers and reopens.
	 */
	String previousTag;

	public void start()
	{
		tagManager.registerTag(TAG, itemId -> shownItems.contains(itemId));
		clientThread.invoke(() -> bankInitialised = bankMemory.isBankOpen());
	}

	public void stop()
	{
		clientThread.invoke(() ->
		{
			close();
			tagManager.unregisterTag(TAG);
			bankInitialised = false;
		});
	}

	/**
	 * Bank Tags reopens its remembered tab as the bank initialises, so ours opens once the init is over: opening a tab runs
	 * a script, which can't run inside another.
	 */
	public void onScriptPostFired(ScriptPostFired event)
	{
		if (event.getScriptId() == ScriptID.BANKMAIN_INIT)
		{
			bankInitialised = true;
			forgetItems();
			clientThread.invokeLater(this::refresh);
		}
	}

	public void onWidgetClosed(WidgetClosed event)
	{
		if (event.getGroupId() == InterfaceID.BANKMAIN)
		{
			bankInitialised = false;
			forgetItems();
		}
	}

	/**
	 * Opens or updates the tab for the items the sub-step withdraws now, while the bank is open. An item the plan no longer
	 * wants leaves the tab unless it was withdrawn: the plan can change once the bank's real contents load.
	 */
	public void refresh()
	{
		if (!bankInitialised || !bankMemory.isBankOpen())
		{
			return;
		}
		Set<Integer> wanted = config.withdrawTab() ? guide.getHighlights().getBankItems() : Set.of();
		if (wanted.isEmpty())
		{
			close();
			return;
		}
		List<Integer> kept = shownItems.stream().filter(id -> wanted.contains(id) || isCarried(id)).collect(toList());
		boolean joins = !kept.containsAll(wanted);
		wanted.stream().filter(id -> !kept.contains(id)).sorted().forEach(kept::add);
		if (kept.equals(shownItems))
		{
			return;
		}
		shownItems = List.copyOf(kept);
		layoutManager.saveLayout(new Layout(TAG, shownItems.stream().mapToInt(Integer::intValue).toArray()));
		String activeTag = bankTags.getActiveTag();
		if (joins || TAG.equals(activeTag))
		{
			if (!TAG.equals(activeTag))
			{
				previousTag = activeTag;
			}
			bankTags.openBankTag(TAG, 0);
		}
	}

	private boolean isCarried(int itemId)
	{
		return isIn(InventoryID.INV, itemId) || isIn(InventoryID.WORN, itemId);
	}

	private boolean isIn(int containerId, int itemId)
	{
		ItemContainer container = client.getItemContainer(containerId);
		return container != null && container.contains(itemId);
	}

	private void close()
	{
		if (TAG.equals(bankTags.getActiveTag()))
		{
			reopenPreviousTag();
		}
		forgetItems();
		previousTag = null;
	}

	private void reopenPreviousTag()
	{
		if (previousTag == null)
		{
			bankTags.closeBankTag();
		}
		else
		{
			bankTags.openBankTag(previousTag, 0);
		}
	}

	private void forgetItems()
	{
		if (!shownItems.isEmpty())
		{
			layoutManager.removeLayout(TAG);
		}
		shownItems = List.of();
	}
}
