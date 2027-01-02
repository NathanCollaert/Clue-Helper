package com.cluehelper.guide;

import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Bank;
import com.cluehelper.model.Condition;
import com.cluehelper.model.SpellbookChange;
import com.cluehelper.model.Step;
import com.cluehelper.model.SubStep;
import com.cluehelper.model.Target;
import com.cluehelper.model.Transport;
import com.cluehelper.player.ClueInHand;
import com.cluehelper.player.PlayerReader;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.route.Route;
import com.cluehelper.route.Routes;
import com.cluehelper.show.MarksInJson;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.RequiredArgsConstructor;
import net.runelite.api.Client;
import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.config.RuneScapeProfileType;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;

/**
 * Writes what the guide was given, what it held and what was marked at each tick into the recordings repository, a file a clue step.
 * It has to come from the plugin's own injector, whose guide it records.
 */
@Singleton
public class Recorder
{
	private static final float AFTER_THE_BOX = -6;
	private static final int LONGEST_NAME = 60;

	@Inject
	private Client client;

	@Inject
	private EventBus eventBus;

	@Inject
	private ScheduledExecutorService executor;

	@Inject
	private BakedFile bakedFile;

	@Inject
	private Evaluator evaluator;

	@Inject
	private PlayerReader playerReader;

	@Inject
	private ClueInHand clueInHand;

	@Inject
	private Routes routes;

	@Inject
	private Guide guide;

	@Inject
	private MarksInJson marks;

	/** The conditions whose vars are written. Empty until the baked files are read. */
	private volatile List<Condition> leavesReadingANumber = List.of();
	private volatile boolean on;

	private Routes.Answer lastAnswerAtTheBank;
	/** Null while nothing is written. */
	private OpenFile file;
	private String lastWritten = "nothing written yet";

	public void start()
	{
		executor.execute(() -> leavesReadingANumber = evaluator.leavesReadingANumber(Stream.concat(everyBakedCondition(), Stream.of(stashUnitsTakeWhatIsWorn()))));
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
	}

	public void turn(boolean on)
	{
		this.on = on;
	}

	/** The name of the file that is written now. For the client thread. */
	public Optional<String> openFile()
	{
		return Optional.ofNullable(file).map(OpenFile::name);
	}

	/** How many ticks the file that is written now holds. For the client thread. */
	public int ticksInTheOpenFile()
	{
		return file == null ? 0 : file.ticks;
	}

	/** Moves files of no whole play out of the recordings, the open one too, once their last ticks are written. For the client thread. */
	public void breakOff(Collection<String> names)
	{
		if (file != null && names.contains(file.name()))
		{
			lastWritten = "broke off " + file.inWords();
			file = null;
		}
		moveOut(names, Recording.BROKEN_OFF);
	}

	/** Moves files that a newer play took the place of out of the recordings. */
	public void replace(Collection<String> names)
	{
		moveOut(names, Recording.REPLACED);
	}

	private void moveOut(Collection<String> names, Path folder)
	{
		List<String> toMove = names.stream()
			.flatMap(name -> Stream.of(name, beside(name, Recording.MOVES_ENDING), beside(name, Recording.JUDGE_ENDING)))
			.collect(Collectors.toList());
		executor.execute(() -> toMove.stream().filter(name -> Files.exists(Recording.FOLDER.resolve(name))).forEach(name -> moveOut(name, folder)));
	}

	/** Writes how long each piece of a recording's way took beside it, a line a piece. */
	public void writeMoves(String recording, List<String> lines)
	{
		write(lines, beside(recording, Recording.MOVES_ENDING));
	}

	/** Writes how the plugin's first version would have gone there beside a recording. */
	public void writeTheFirstVersionsWay(String recording, String json)
	{
		write(List.of(json), beside(recording, Recording.JUDGE_ENDING));
	}

	private void write(List<String> lines, String name)
	{
		Path path = Recording.FOLDER.resolve(name);
		executor.execute(() ->
		{
			try
			{
				Files.write(path, lines);
			}
			catch (IOException e)
			{
				throw new UncheckedIOException("What goes beside a recording cannot be written to " + path, e);
			}
		});
	}

	private static String beside(String recording, String ending)
	{
		return recording.replace(Recording.FILE_ENDING, ending);
	}

	/** The name is free again then, so an earlier one of it may be there already. */
	private static void moveOut(String name, Path folder)
	{
		try
		{
			Files.createDirectories(folder);
			Files.move(Recording.FOLDER.resolve(name), folder.resolve(System.currentTimeMillis() + "-" + name));
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The recording " + name + " cannot be moved out", e);
		}
	}

	/** For the client thread. */
	public String inWords()
	{
		if (file != null)
		{
			return file.inWords();
		}
		return (on ? "waits for a clue, with the bank closed; " : "off; ") + lastWritten;
	}

	@Subscribe(priority = AFTER_THE_BOX)
	public void onGameTick(GameTick tick)
	{
		Optional<PlayerState> player = playerReader.state();
		Routes.Answer answer = routes.getAnswer();
		boolean isBankOpen = player.map(PlayerState::isBankOpen).orElse(false);
		if (isBankOpen)
		{
			lastAnswerAtTheBank = answer;
		}
		boolean isOnASpecialWorld = RuneScapeProfileType.getCurrent(client) != RuneScapeProfileType.STANDARD;
		if (!on || player.isEmpty() || isOnASpecialWorld)
		{
			endTheFile();
			return;
		}
		boolean isTheFirstTickOfALogin = player.get().getTicksSinceLogin() == 1;
		if (isTheFirstTickOfALogin)
		{
			endTheFile();
		}
		// Only then does the guide remember nothing of a bank, as the guide of a replay at its first line.
		boolean canAFileBegin = !isBankOpen && answer != lastAnswerAtTheBank && !leavesReadingANumber.isEmpty();
		recordTick(clueInHand.steps().stream().findFirst().orElse(null), player.get(), answer, canAFileBegin);
	}

	/** The tick at which a step is gone or another is the last of its file, and the first of the next. */
	private void recordTick(Step step, PlayerState player, Routes.Answer answer, boolean canAFileBegin)
	{
		String key = step == null ? null : step.getKey();
		Recording.Tick tick = new Recording.Tick(key, withOnlyTheItemsNamed(player, itemsNamedBy(step, answer.getRoute())), answer,
			Recording.shownInJson(guide.getShown()), marks.now(),
			guide.carriedOver == null ? null : guide.carriedOver.getTakenAt());
		if (file != null)
		{
			write(tick);
			if (file.step.equals(key))
			{
				return;
			}
			endTheFile();
		}
		if (key != null && canAFileBegin)
		{
			file = new OpenFile(key, newFileFor(key), new Recording.Writer(leavesReadingANumber));
			write(tick);
		}
	}

	private void write(Recording.Tick tick)
	{
		Path path = file.path;
		String line = file.writer.next(tick) + "\n";
		file.ticks++;
		executor.execute(() -> append(path, line));
	}

	private void endTheFile()
	{
		if (file != null)
		{
			lastWritten = "wrote " + file.inWords();
			file = null;
		}
	}

	private static void append(Path path, String line)
	{
		try
		{
			Files.writeString(path, line, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("A tick cannot be written to " + path, e);
		}
	}

	/** An empty file named after the step, numbered from the second on. */
	private static Path newFileFor(String step)
	{
		String words = step.replaceAll("[^A-Za-z0-9]+", "-").replaceAll("^-|-$", "");
		String name = words.substring(0, Math.min(words.length(), LONGEST_NAME));
		Path path = IntStream.iterate(1, number -> number + 1)
			.mapToObj(number -> Recording.FOLDER.resolve(name + (number == 1 ? "" : "-" + number) + Recording.FILE_ENDING))
			.filter(Files::notExists)
			.findFirst()
			.orElseThrow();
		try
		{
			Files.createDirectories(Recording.FOLDER);
			return Files.createFile(path);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The recording " + path + " cannot be made", e);
		}
	}

	/** The recordings may be read by others one day: a whole bank is not for them. */
	private static PlayerState withOnlyTheItemsNamed(PlayerState player, Set<Integer> named)
	{
		Map<Remembered.Storage, Remembered.Seen> stored = player.getStored().entrySet().stream()
			.collect(Collectors.toMap(Map.Entry::getKey, storage -> new Remembered.Seen(
				storage.getValue().getItems().entrySet().stream()
					.filter(item -> named.contains(item.getKey()))
					.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)),
				storage.getValue().getMinuteLastSeen())));
		return player.toBuilder().stored(stored).build();
	}

	/** By the sub-steps of the step and of the route's moves, and by the route's stop. */
	private static Set<Integer> itemsNamedBy(Step step, Route route)
	{
		Stream<List<SubStep>> programs = Stream.concat(Stream.ofNullable(step).flatMap(Recorder::programsOf),
			Stream.ofNullable(route).flatMap(held -> held.rows().stream()).map(Transport::getProgram));
		Stream<Integer> toWithdraw = Stream.ofNullable(route).map(Route::getStop).filter(Objects::nonNull)
			.flatMap(stop -> stop.getWithdrawals().stream())
			.map(Route.Withdrawal::getItem);
		return Stream.concat(programs.filter(Objects::nonNull).flatMap(List::stream).flatMap(Recorder::itemsNamedBy), toWithdraw)
			.collect(Collectors.toSet());
	}

	private static Stream<Step.Part> partsOf(Step step)
	{
		return Stream.ofNullable(step.getParts()).flatMap(List::stream);
	}

	private static Stream<List<SubStep>> programsOf(Step step)
	{
		return Stream.concat(partsOf(step).map(Step.Part::getProgram), Stream.of(step).map(Step::getProgram));
	}

	private static Stream<Integer> itemsNamedBy(SubStep subStep)
	{
		Stream<Integer> clicked = Stream.ofNullable(subStep.getTarget()).map(Target::getItems).filter(Objects::nonNull).flatMap(List::stream);
		return Stream.concat(clicked, conditionsOf(subStep).flatMap(Recorder::itemsNamedIn));
	}

	private static Stream<Integer> itemsNamedIn(Condition condition)
	{
		Stream<Integer> own = Stream.concat(Stream.ofNullable(condition.getHas()).flatMap(has -> has.getItems().stream()),
			Stream.ofNullable(condition.getWears()).flatMap(wears -> wears.getItems().stream()));
		Stream<Condition> parts = Stream.of(condition.getAll(), condition.getAny(), condition.getNone()).filter(Objects::nonNull).flatMap(List::stream);
		return Stream.concat(own, parts.flatMap(Recorder::itemsNamedIn));
	}

	private static Stream<Condition> conditionsOf(SubStep subStep)
	{
		return Stream.of(subStep.getDoneWhen(), subStep.getOnlyWhen()).filter(Objects::nonNull);
	}

	/** The guide reads it for what is left to do after a step, and no baked condition does. */
	private static Condition stashUnitsTakeWhatIsWorn()
	{
		return Condition.builder().var(new Condition.Var(false, VarbitID.OPTION_HIDEY_HOLES_EQUIPPED, Condition.Var.Test.IS, 1)).build();
	}

	private Stream<Condition> everyBakedCondition()
	{
		List<Step> steps = bakedFile.load("steps", Step.class);
		List<Transport> rows = Stream.of("transports", "crossings")
			.flatMap(table -> bakedFile.load(table, Transport.class).stream())
			.collect(Collectors.toList());
		return Stream.of(
				steps.stream().map(Step::getNeeds),
				steps.stream().flatMap(Recorder::partsOf).map(Step.Part::getDone),
				steps.stream().flatMap(Recorder::partsOf).map(Step.Part::getOnlyWhen),
				rows.stream().map(Transport::getNeeds),
				bakedFile.load("banks", Bank.class).stream().map(Bank::getNeeds),
				bakedFile.load("spellbook-changes", SpellbookChange.class).stream().map(SpellbookChange::getNeeds),
				Stream.concat(steps.stream().flatMap(Recorder::programsOf), rows.stream().map(Transport::getProgram))
					.filter(Objects::nonNull).flatMap(List::stream).flatMap(Recorder::conditionsOf))
			.flatMap(Function.identity())
			.filter(Objects::nonNull);
	}

	@RequiredArgsConstructor
	private static final class OpenFile
	{
		private final String step;
		private final Path path;
		private final Recording.Writer writer;
		private int ticks;

		private String name()
		{
			return path.getFileName().toString();
		}

		private String inWords()
		{
			return name() + ", " + ticks + " ticks";
		}
	}
}
