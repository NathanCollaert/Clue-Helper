package com.cluehelper.show;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.Guide;
import com.google.common.primitives.Ints;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.*;
import javax.inject.*;
import net.runelite.api.Client;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.vars.InputType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.*;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.banktags.*;
import net.runelite.client.plugins.banktags.tabs.Layout;

/**
 * Opens a tab of RuneLite's Bank Tags with only what the guide has the player withdraw, once for each list, and then what
 * was open before. Bank Tags saves the name of the tag tab that is open, so the plugin's never stays open.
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

	/** Also those taken already or asked no more, so that nothing moves under the mouse. */
	List<Integer> items = List.of();
	/** Opens the tag tab again that was open before, as it was. Null for none: the game itself keeps the tab of its own. */
	Consumer<BankTagsPlugin> before;
	/** Once for a list: a player who picks another tab keeps it. */
	boolean opened;
	boolean isTheBankOpening;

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
			show(List.of());
			tagManager.unregisterTag(NAME);
		});
	}

	@Subscribe(priority = BETWEEN_THE_GUIDE_AND_THE_MARKS)
	public void onGameTick(GameTick tick)
	{
		showWhatIsToWithdraw();
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded loaded)
	{
		isTheBankOpening |= loaded.getGroupId() == InterfaceID.BANKMAIN;
	}

	/** Before the bank is drawn for the first time: the tick comes after that. */
	@Subscribe
	public void onBeforeRender(BeforeRender frame)
	{
		if (isTheBankOpening)
		{
			isTheBankOpening = false;
			showWhatIsToWithdraw();
		}
	}

	/** Known by its line: that its items are clicked in the bank is said only from the bank's first tick on. */
	private void showWhatIsToWithdraw()
	{
		Guide.Shown shown = guide.getShown();
		Guide.Entry now = shown == null || !config.withdrawTab() ? null : shown.getNow();
		boolean isStillToWithdraw = now != null && !now.itemsToClick().isEmpty()
			&& now.getSubStep().getLine().equals(guide.lineOf(Guide.Line.WITHDRAW));
		show(isStillToWithdraw ? now.getPictures().stream().map(Guide.Picture::getItem).collect(Collectors.toList()) : List.of());
	}

	/** @param toWithdraw empty to close the tab */
	private void show(List<Integer> toWithdraw)
	{
		boolean isOurs = NAME.equals(savedByBankTags.tab());
		if (partFinder.shown(InterfaceID.Bankmain.UNIVERSE).isEmpty())
		{
			before = opened && !(isOurs && savedByBankTags.rememberTab()) ? null : before;
			close(isOurs);
		}
		else if (toWithdraw.isEmpty())
		{
			Consumer<BankTagsPlugin> toOpenAgain = isOurs || !opened ? before : null;
			before = null;
			close(isOurs);
			if (toOpenAgain != null)
			{
				bankTagsIfOn().ifPresent(toOpenAgain);
			}
		}
		else if (!isInUse() && (!opened || isOurs && !items.containsAll(toWithdraw)))
		{
			before = isOurs || bankTags.getActiveTag() == null ? before : bankTagsIfOn().map(WithdrawTab::openingAgain).orElse(null);
			items = Stream.concat(items.stream(), toWithdraw.stream()).distinct().collect(Collectors.toList());
			opened = true;
			// A layout has each item at its place, and a placeholder there once the bank has none left. This one is not saved.
			bankTagsIfOn().ifPresent(on -> on.openTag(NAME, new Layout(NAME, Ints.toArray(items)), 0));
		}
	}

	private static Consumer<BankTagsPlugin> openingAgain(BankTagsPlugin asItIs)
	{
		String tag = asItIs.getActiveTag();
		Layout layout = asItIs.getActiveLayout();
		int options = asItIs.getOptions();
		return on -> on.openTag(tag, layout, options);
	}

	private void close(boolean isOurs)
	{
		opened = false;
		items = List.of();
		if (isOurs)
		{
			bankTags.closeBankTag();
		}
	}

	private Optional<BankTagsPlugin> bankTagsIfOn()
	{
		return pluginManager.getPlugins().stream()
			.filter(plugin -> plugin instanceof BankTagsPlugin && pluginManager.isPluginActive(plugin))
			.map(BankTagsPlugin.class::cast)
			.findFirst();
	}

	/** Opening a tag tab ends a search or an amount being typed, and leaves the potion storage open behind it. */
	private boolean isInUse()
	{
		return client.getVarcIntValue(VarClientID.MESLAYERMODE) != InputType.NONE.getType()
			|| client.getVarbitValue(VarbitID.BANK_CURRENTTAB) == POTION_STORAGE;
	}
}
