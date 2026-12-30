package com.cluehelper.show;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.Guide;
import com.cluehelper.model.Target;
import com.cluehelper.step.StepWatcher;
import java.awt.event.KeyEvent;
import java.util.Optional;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.*;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.Keybind;
import net.runelite.client.eventbus.*;
import net.runelite.client.input.*;

/**
 * Fills in the game's prompt for a number at a press of a key: a question's answer, or how many are still to withdraw.
 * Never without that press, and the player sends it: the Plugin Hub refuses what types by itself.
 */
@Singleton
public class NumberPrompt implements KeyListener
{
	private static final float AFTER_THE_GUIDE = -5;
	private static final String WITHDRAW_X = "Withdraw-X";
	/** In the prompt's own black, and the dark blue it has for what is typed. */
	private static final String WITH_THE_KEY = "Press <col=000080>%s</col> for <col=000080>%s</col>";
	private static final String WITHOUT_A_KEY = "Enter <col=000080>%s</col>";
	private static final int BLACK = 0;
	private static final int ABOVE_WHAT_IS_ASKED = -31;
	private static final int LINE_HEIGHT = 20;

	@Inject
	EventBus eventBus;

	@Inject
	KeyManager keyManager;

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

	/** The item whose amount the bank asks. 0 where the last click was another. */
	int withdrawn;
	/** Null until the first number. */
	Widget line;

	public void start()
	{
		eventBus.register(this);
		keyManager.registerKeyListener(this);
	}

	public void stop()
	{
		keyManager.unregisterKeyListener(this);
		eventBus.unregister(this);
		clientThread.invoke(this::hideLine);
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked click)
	{
		withdrawn = Target.isTheSame(click.getMenuOption(), WITHDRAW_X) ? click.getItemId() : 0;
	}

	@Subscribe(priority = AFTER_THE_GUIDE)
	public void onGameTick(GameTick tick)
	{
		numberAsked().ifPresentOrElse(this::showLine, this::hideLine);
	}

	/** Not at once: the game is still laying the prompt out. */
	@Subscribe
	public void onVarClientIntChanged(VarClientIntChanged event)
	{
		if (event.getIndex() == VarClientID.MESLAYERMODE)
		{
			clientThread.invokeLater(() -> onGameTick(null));
		}
	}

	private Optional<Integer> numberAsked()
	{
		Guide.Shown shown = guide.getShown();
		Guide.Entry now = shown == null ? null : shown.getNow();
		if (now == null || client.getVarcIntValue(VarClientID.MESLAYERMODE) != StepWatcher.NUMBER_ASKED)
		{
			return Optional.empty();
		}
		if (partFinder.shown(InterfaceID.Bankmain.UNIVERSE).isEmpty())
		{
			return Optional.ofNullable(now.getTarget()).map(Target::getAnswer);
		}
		return now.getPictures().stream()
			.filter(picture -> now.getWhere() == Guide.Where.BANK && picture.getItem() == withdrawn && !picture.isTaken())
			.map(Guide.Picture::getLeft)
			.findFirst();
	}

	/** Made anew each time: another prompt may have cleared the layer. */
	private void showLine(int number)
	{
		line = client.getWidget(InterfaceID.Chatbox.MES_LAYER).createChild(0, WidgetType.TEXT)
			.setText(isAKeyOn() ? String.format(WITH_THE_KEY, config.numberKey(), number) : String.format(WITHOUT_A_KEY, number))
			.setTextColor(BLACK)
			.setFontId(FontID.BOLD_12)
			.setXTextAlignment(WidgetTextAlignment.CENTER)
			.setYPositionMode(WidgetPositionMode.ABSOLUTE_CENTER)
			.setOriginalY(ABOVE_WHAT_IS_ASKED)
			.setWidthMode(WidgetSizeMode.MINUS)
			.setOriginalHeight(LINE_HEIGHT);
		line.revalidate();
	}

	private void hideLine()
	{
		if (line != null)
		{
			line.setHidden(true);
		}
	}

	/** The game takes no letter E in a number, so the key may reach it too: one that types a digit is the player's own choice. */
	@Override
	public void keyPressed(KeyEvent event)
	{
		if (isAKeyOn() && config.numberKey().matches(event))
		{
			clientThread.invoke(() -> numberAsked().ifPresent(this::fillIn));
		}
	}

	private boolean isAKeyOn()
	{
		return config.hotkeys() && !config.numberKey().equals(Keybind.NOT_SET);
	}

	private void fillIn(int number)
	{
		client.setVarcStrValue(VarClientID.MESLAYERINPUT, String.valueOf(number));
		client.getWidget(InterfaceID.Chatbox.MES_TEXT2).setText(number + "*");
	}

	@Override
	public void keyTyped(KeyEvent event)
	{
	}

	@Override
	public void keyReleased(KeyEvent event)
	{
	}
}
