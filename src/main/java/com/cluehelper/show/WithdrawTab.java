package com.cluehelper.show;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.Guide;
import java.util.*;
import java.util.stream.Collectors;
import javax.inject.*;
import net.runelite.api.Client;
import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.vars.InputType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.*;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.banktags.*;

/**
 * Opens a tab of RuneLite's Bank Tags with only what the guide has the player withdraw, once for each list, and then the
 * tag tab that was open before. Bank Tags saves the name of the tag tab that is open, so the plugin's never stays open.
 */
@Singleton
public class WithdrawTab
{
	/** What is marked in the bank is found after the tab is laid out. */
	private static final float BETWEEN_THE_GUIDE_AND_THE_MARKS = -4.5f;
	/** Bank Tags shows it above the bank. The player's own are in lower case. */
	private static final String NAME = "Clue Helper";
	private static final int POTION_STORAGE = 15;

	@Inject
	EventBus eventBus;

	@Inject
	Client client;

	@Inject
	ClientThread clientThread;

	@Inject
	ClueHelperConfig config;

	@Inject
	Guide guide;

	@Inject
	PartFinder partFinder;

	@Inject
	PluginManager pluginManager;

	@Inject
	TagManager tagManager;

	@Inject
	BankTagsService bankTags;

	/** Only read: Bank Tags writes it itself. */
	BankTagsConfig savedByBankTags;

	/** Also those taken already, so that nothing moves under the mouse. */
	Set<Integer> items = Set.of();
	/** The player's own tag tab, to open again. Null for none. */
	String before;
	/** Once for a list: a player who picks another tab keeps it. */
	boolean opened;

	@Inject
	void init(ConfigManager configManager)
	{
		savedByBankTags = configManager.getConfig(BankTagsConfig.class);
	}

	public void start()
	{
		clientThread.invoke(() -> tagManager.registerTag(NAME, item -> items.contains(item)));
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
		// After a tick that is still running, which would open the tab again.
		clientThread.invoke(() ->
		{
			show(Set.of());
			tagManager.unregisterTag(NAME);
		});
	}

	@Subscribe(priority = BETWEEN_THE_GUIDE_AND_THE_MARKS)
	public void onGameTick(GameTick tick)
	{
		Guide.Shown shown = guide.getShown();
		Guide.Entry now = shown == null || !config.withdrawTab() ? null : shown.getNow();
		boolean isStillToWithdraw = now != null && now.getWhere() == Guide.Where.BANK && !now.itemsToClick().isEmpty();
		show(isStillToWithdraw ? now.getPictures().stream().map(Guide.Picture::getItem).collect(Collectors.toSet()) : Set.of());
	}

	/** @param toWithdraw empty to close the tab */
	private void show(Set<Integer> toWithdraw)
	{
		boolean isOurs = NAME.equals(savedByBankTags.tab());
		if (partFinder.shown(InterfaceID.Bankmain.UNIVERSE).isEmpty())
		{
			before = opened && !(isOurs && savedByBankTags.rememberTab()) ? null : before;
			close(isOurs);
		}
		else if (toWithdraw.isEmpty())
		{
			String toOpenAgain = isOurs || !opened ? before : null;
			before = null;
			close(isOurs);
			open(toOpenAgain, BankTagsService.OPTION_ALLOW_MODIFICATIONS);
		}
		else if (!isInUse() && (!opened || isOurs && !items.containsAll(toWithdraw)))
		{
			before = isOurs || bankTags.getActiveTag() == null ? before : bankTags.getActiveTag();
			items = toWithdraw;
			opened = true;
			open(NAME, BankTagsService.OPTION_NO_LAYOUT);
		}
	}

	private void close(boolean isOurs)
	{
		opened = false;
		items = Set.of();
		if (isOurs)
		{
			bankTags.closeBankTag();
		}
	}

	/** @param tag null for none */
	private void open(String tag, int options)
	{
		if (tag != null && pluginManager.getPlugins().stream().anyMatch(plugin -> plugin instanceof BankTagsPlugin && pluginManager.isPluginActive(plugin)))
		{
			bankTags.openBankTag(tag, options);
		}
	}

	/** Opening a tag tab ends a search or an amount being typed, and leaves the potion storage open behind it. */
	private boolean isInUse()
	{
		return client.getVarcIntValue(VarClientID.MESLAYERMODE) != InputType.NONE.getType()
			|| client.getVarbitValue(VarbitID.BANK_CURRENTTAB) == POTION_STORAGE;
	}
}
