package com.cluehelper.campaign;

import ch.qos.logback.classic.*;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.cluehelper.ConditionInWords;
import com.cluehelper.guide.*;
import com.cluehelper.route.Routes;
import com.cluehelper.show.MarksInJson;
import com.google.inject.Injector;
import java.io.*;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.events.*;
import net.runelite.client.eventbus.*;
import net.runelite.client.game.ItemManager;
import org.slf4j.LoggerFactory;

/** Writes what the game said, what was clicked and what the plugin showed, for reading a play back without the player copying it. */
class GameLog
{
	private static final Path FILE = Path.of("build", "dev-game-log.txt");
	private static final float AFTER_THE_BOX = -6;
	private static final List<String> LINES_OF_THE_ROUTE = List.of("Route asked for: ", "Refused by the game: ");
	/** The scripts that build the game's two windows of lines, as Better Teleport Menu has them. */
	private static final int LIST_SETUP = 219;
	private static final int NEW_LIST_SETUP = 9142;

	@Inject
	private Client client;

	@Inject
	private ScheduledExecutorService executor;

	@Inject
	private EventBus eventBus;

	@Inject
	private ItemManager itemManager;

	@Inject
	private ConditionInWords conditionInWords;

	private final AppenderBase<ILoggingEvent> heard = new AppenderBase<>()
	{
		@Override
		protected void append(ILoggingEvent logged)
		{
			String line = logged.getFormattedMessage();
			if (LINES_OF_THE_ROUTE.stream().anyMatch(line::startsWith))
			{
				write("ROUTE", line);
			}
		}
	};

	private Guide guide;
	private MarksInJson marks;
	private String boxLastTick;
	private String marksLastTick;
	private long tickedAt;

	void start(Injector mainPlugin)
	{
		guide = mainPlugin.getInstance(Guide.class);
		marks = mainPlugin.getInstance(MarksInJson.class);
		heard.setContext((LoggerContext) LoggerFactory.getILoggerFactory());
		heard.start();
		loggers().forEach(logger ->
		{
			logger.setLevel(Level.DEBUG);
			// Not to the console as well: a line a tick walked.
			logger.setAdditive(false);
			logger.addAppender(heard);
		});
		eventBus.register(this);
	}

	void stop()
	{
		eventBus.unregister(this);
		loggers().forEach(logger -> logger.detachAppender(heard));
	}

	private static Stream<Logger> loggers()
	{
		return Stream.of(Routes.class, MoveClicks.class).map(logging -> (Logger) LoggerFactory.getLogger(logging));
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged change)
	{
		write("STATE", String.valueOf(change.getGameState()));
	}

	@Subscribe
	public void onChatMessage(ChatMessage said)
	{
		write(String.valueOf(said.getType()), said.getMessage());
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked click)
	{
		write("CLICK", click.getMenuOption() + "\t" + click.getMenuTarget());
	}

	/** A list's title is what a hotkey for its lines is saved under: the tools' table of them is filled from here. */
	@Subscribe
	public void onScriptPreFired(ScriptPreFired script)
	{
		if (script.getScriptId() == LIST_SETUP)
		{
			write("LIST", String.valueOf(client.getObjectStack()[client.getObjectStackSize() - 1]));
		}
		else if (script.getScriptId() == NEW_LIST_SETUP)
		{
			write("LIST", String.valueOf(script.getScriptEvent().getArguments()[1]));
		}
	}

	@Subscribe(priority = AFTER_THE_BOX)
	public void onWayAnswered(Routes.WayAnswered answered)
	{
		// The client counts a tick on as soon as it is over, so without this the line reads as one of the next tick.
		write("ANSWERED", "between two ticks, " + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - tickedAt) + " ms after the last");
		writeWhatIsShown();
	}

	@Subscribe(priority = AFTER_THE_BOX)
	public void onGameTick(GameTick tick)
	{
		tickedAt = System.nanoTime();
		writeWhatIsShown();
	}

	private void writeWhatIsShown()
	{
		String box = GuideInWords.of(guide.getShown(), item -> itemManager.getItemComposition(item).getName(), conditionInWords::of);
		if (!box.equals(boxLastTick))
		{
			boxLastTick = box;
			write("GUIDE", box);
		}
		String marked = String.valueOf(marks.now());
		if (!marked.equals(marksLastTick))
		{
			marksLastTick = marked;
			write("MARKS", marked);
		}
	}

	private void write(String kind, String line)
	{
		String written = client.getTickCount() + "\t" + kind + "\t" + line + "\n";
		executor.execute(() -> append(written));
	}

	private static void append(String line)
	{
		try
		{
			Files.createDirectories(FILE.getParent());
			Files.writeString(FILE, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(FILE + " cannot be written", e);
		}
	}
}
