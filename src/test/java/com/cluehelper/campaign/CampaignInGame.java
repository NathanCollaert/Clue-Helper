package com.cluehelper.campaign;

import ch.qos.logback.classic.*;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.cluehelper.*;
import com.cluehelper.campaign.Campaign.*;
import com.cluehelper.campaign.CampaignPanel.*;
import com.cluehelper.data.BakedFile;
import com.cluehelper.guide.*;
import com.cluehelper.model.*;
import com.cluehelper.player.*;
import com.cluehelper.route.Routes;
import com.cluehelper.show.*;
import com.cluehelper.show.MenuMarks.Clickable;
import com.google.inject.Injector;
import java.awt.Image;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.stream.*;
import javax.imageio.ImageIO;
import javax.inject.*;
import javax.swing.SwingUtilities;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.*;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.*;
import net.runelite.client.eventbus.*;
import net.runelite.client.input.KeyManager;
import net.runelite.client.ui.*;
import net.runelite.client.util.*;
import org.slf4j.LoggerFactory;

/** Plays the campaign in the client: sets the next step as a mock clue, sees it end, and keeps how it went. Its fields are for the client thread. */
@Singleton
public class CampaignInGame implements CampaignPanel.Controls
{
	private static final float AFTER_THE_RECORDER = -7;
	/** Where the Crafting cape and the Max cape land, four tiles from the guild's bank chest. */
	private static final WorldPoint CRAFTING_GUILD = new WorldPoint(2931, 3286, 0);
	private static final int AT_THE_GUILD = 5;
	private static final Target BANK_CHEST = Target.builder().objects(List.of(ObjectID.DIARY_GUILD_BANKCHEST)).at(new WorldPoint(2936, 3280, 0)).option("Use").build();
	/** No clue, so that it is never taken for one that was read. */
	private static final Step BACK_TO_THE_GUILD = new Step("back to the guild", null, Step.Kind.PUT_BACK, CRAFTING_GUILD, null, null, null, null, null);
	private static final float BETWEEN_THE_PLAYER_AND_THE_ROUTE = -2.5f;
	private static final float BETWEEN_THE_GUIDE_AND_THE_BOX = -4.5f;
	private static final int TICKS_WITHOUT_AN_ANSWER = 5;
	private static final int TO_COME_SHOWN = 3;
	private static final Filter EVERY_STEP = new Filter(null, null);
	private static final String NO_MOCK = "";
	/** Not in git: a picture can show names and chat. */
	private static final Path SCREENSHOTS = CampaignFile.PATH.resolveSibling(Path.of("..", "screenshots"));
	// The game log keeps the lines of the last two from the root logger.
	private static final List<String> LOGGERS = List.of(Logger.ROOT_LOGGER_NAME, Routes.class.getName(), MoveClicks.class.getName());

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ScheduledExecutorService executor;

	@Inject
	private EventBus eventBus;

	@Inject
	private KeyManager keyManager;

	@Inject
	private DrawManager drawManager;

	@Inject
	private BakedFile bakedFile;

	@Inject
	private MockClue mockClue;

	@Inject
	private MovesInGame moves;

	@Inject
	private FirstVersionsWay firstVersionsWay;

	@Inject
	private MarkTool markTool;

	private Recorder recorder;
	private ClueInHand clueInHand;
	private PlayerReader playerReader;
	private Guide guide;
	private Routes routes;
	private TargetFinder targetFinder;
	private BoxFaults boxFaults;

	private Runnable openPanel;
	private CampaignPanel panel;
	private Map<String, Step> stepByKey;
	private String commit;
	private String fingerprint;
	private long seed;
	/** Without a tier until one is saved for it. */
	private final Map<Tier, Kit> kits = new EnumMap<>(Tier.class);
	private EventBus.Subscriber pretending;
	private EventBus.Subscriber kitInTheBox;
	/** Null until the saved campaign is read. */
	private Campaign campaign;
	private Asks asks;

	private State state = State.PAUSED;
	private Filter filter = EVERY_STEP;
	private String typed = "";
	/** To be set before the next of the order. Null for none. */
	private String picked;
	/** Null while no step is in hand. */
	private Play play;
	/** The last one, for as long as a note belongs to it. Null once the next one is clicked on. */
	private Play ended;
	/** The step whose picture was taken for the note that is being written. Null for none. */
	private Play pictured;
	/** At the end of the next tick, the last of a step that may just have ended. */
	private boolean isRecorderToStop;

	private final Queue<String> flagsFromTheLog = new ConcurrentLinkedQueue<>();
	private final HotkeyListener finishKey = hotkey(KeyEvent.VK_F, this::finish);
	private final HotkeyListener pretendKey = hotkey(KeyEvent.VK_D, this::pretend);
	private final HotkeyListener failedKey = hotkey(KeyEvent.VK_X, this::askForANote);
	private final AppenderBase<ILoggingEvent> log = new AppenderBase<>()
	{
		@Override
		protected void append(ILoggingEvent logged)
		{
			CampaignFlags.of(logged).ifPresent(flagsFromTheLog::add);
		}
	};

	/**
	 * For the Swing thread.
	 *
	 * @param mainPlugin whose recorder, route and guide are followed
	 * @param openPanel  shows this panel in the sidebar
	 */
	public PluginPanel start(Injector mainPlugin, Runnable openPanel)
	{
		this.openPanel = openPanel;
		recorder = mainPlugin.getInstance(Recorder.class);
		clueInHand = mainPlugin.getInstance(ClueInHand.class);
		playerReader = mainPlugin.getInstance(PlayerReader.class);
		guide = mainPlugin.getInstance(Guide.class);
		routes = mainPlugin.getInstance(Routes.class);
		targetFinder = mainPlugin.getInstance(TargetFinder.class);
		boxFaults = mainPlugin.getInstance(BoxFaults.class);
		panel = new CampaignPanel(this);
		panel.show(Shown.builder().state(State.PAUSED).now("Reading the campaign")
			.why("Every recording is held against the plugin as it is now. Where this stays, the log says what is wrong.").build());
		log.setContext((LoggerContext) LoggerFactory.getILoggerFactory());
		log.start();
		LOGGERS.forEach(name -> ((Logger) LoggerFactory.getLogger(name)).addAppender(log));
		moves.start(mainPlugin);
		firstVersionsWay.start(mainPlugin);
		markTool.start(mainPlugin);
		eventBus.register(this);
		pretending = eventBus.register(GameTick.class, tick -> addWhatIsPretended(), BETWEEN_THE_PLAYER_AND_THE_ROUTE);
		kitInTheBox = eventBus.register(GameTick.class, tick -> showTheKitInTheBox(), BETWEEN_THE_GUIDE_AND_THE_BOX);
		keyManager.registerKeyListener(finishKey);
		keyManager.registerKeyListener(pretendKey);
		keyManager.registerKeyListener(failedKey);
		// The client has one thread for all that is on the executor, and to replay the recordings takes seconds.
		new Thread(this::load, "Clue Helper campaign").start();
		return panel;
	}

	public void stop()
	{
		eventBus.unregister(this);
		moves.stop();
		eventBus.unregister(pretending);
		eventBus.unregister(kitInTheBox);
		keyManager.unregisterKeyListener(finishKey);
		keyManager.unregisterKeyListener(pretendKey);
		keyManager.unregisterKeyListener(failedKey);
		LOGGERS.forEach(name -> ((Logger) LoggerFactory.getLogger(name)).detachAppender(log));
		clientThread.invokeLater(markTool::stop);
		change(State.PAUSED);
	}

	private static HotkeyListener hotkey(int key, Runnable act)
	{
		return new HotkeyListener(() -> new Keybind(key, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK))
		{
			@Override
			public void hotkeyPressed()
			{
				act.run();
			}
		};
	}

	private void load()
	{
		Map<String, Step> steps = bakedFile.load("steps", Step.class).stream().collect(Collectors.toMap(Step::getKey, Function.identity()));
		CampaignFile saved = CampaignFile.read(CampaignFile.PATH);
		Campaign read = Campaign.read(bakedFile, steps, saved);
		Asks asksRead = new Asks(bakedFile.load("campaign-asks", Ask.class), saved.getAnswers());
		String commitNow = commitOfThePlugin();
		String fingerprintNow = ThePluginAsBuilt.fingerprint();
		read.putBackWhatChanged(new Replay()::whatChangedSince, fingerprintNow);
		clientThread.invokeLater(() ->
		{
			stepByKey = steps;
			commit = commitNow;
			fingerprint = fingerprintNow;
			seed = saved.getSeed();
			kits.putAll(saved.getKits());
			campaign = read;
			asks = asksRead;
			recorder.breakOff(saved.getFilesInHand());
			save();
			show();
		});
	}

	private static String commitOfThePlugin()
	{
		try
		{
			Process git = new ProcessBuilder("git", "describe", "--always", "--dirty", "--exclude=*").start();
			return new String(git.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("Git cannot say which commit this is", e);
		}
	}

	@Subscribe(priority = AFTER_THE_RECORDER)
	public void onGameTick(GameTick tick)
	{
		List<String> logged = takeTheFlagsFromTheLog();
		if (campaign == null)
		{
			return;
		}
		if (isRecorderToStop)
		{
			isRecorderToStop = false;
			recorder.turn(false);
		}
		if (state != State.PAUSED)
		{
			recorder.turn(state == State.REAL_CLUES || play != null);
		}
		playerReader.state().ifPresent(player ->
		{
			if (play != null)
			{
				logged.forEach(play.flags::raise);
				follow(player);
			}
			else
			{
				beginTheNext(player);
			}
		});
		show();
	}

	private List<String> takeTheFlagsFromTheLog()
	{
		List<String> taken = new ArrayList<>();
		for (String flag = flagsFromTheLog.poll(); flag != null; flag = flagsFromTheLog.poll())
		{
			taken.add(flag);
		}
		return taken;
	}

	private void beginTheNext(PlayerState player)
	{
		if (state == State.REAL_CLUES)
		{
			stepRead().ifPresent(step -> begin(step, true));
		}
		else if (state == State.RUNNING && (next().isEmpty() || whatKeepsFromSetting(player).isPresent()))
		{
			leadBack(player);
		}
		else if (state == State.RUNNING)
		{
			next().ifPresent(step ->
			{
				if (!mockClue.set(step.getKey(), stepByKey.keySet()))
				{
					throw new IllegalStateException("The Clue Scroll plugin has no clue for the step " + step.getKey());
				}
				begin(step, false);
			});
		}
	}

	/** By the plugin's own guide, as to a clue, once nothing is left to do of the step before. */
	private void leadBack(PlayerState player)
	{
		Optional<Step> putBack = putBackAfterTheMock(player);
		if (putBack.isPresent())
		{
			HiddenField.set(clueInHand, "steps", List.of(putBack.get()));
		}
		else if (next().isPresent() && clueInHand.steps().stream().allMatch(step -> routes.placesStillToDo(step, player).isEmpty()))
		{
			HiddenField.set(clueInHand, "steps", List.of(BACK_TO_THE_GUILD));
		}
	}

	/** The plugin asks for it once Uri comes, and he comes for no mock clue. Empty once the gear is in, or the player is far off. */
	private Optional<Step> putBackAfterTheMock(PlayerState player)
	{
		return Optional.ofNullable(ended)
			.filter(last -> !last.isForReal)
			.map(last -> last.step.getAfterwards())
			.filter(putBack -> !routes.placesStillToDo(putBack, player).isEmpty());
	}

	/** So the route, the guide and the recorder all go by it. */
	private void addWhatIsPretended()
	{
		if (play != null)
		{
			playerReader.state().ifPresent(player -> HiddenField.set(playerReader, "state", play.pretended.addedTo(player)));
		}
	}

	private void showTheKitInTheBox()
	{
		playerReader.state().filter(player -> state == State.RUNNING && play == null && isAtTheGuild(player)).flatMap(this::changeOfKit)
			.ifPresent(change -> HiddenField.set(guide, "shown", new Guide.Shown(change, null, List.of(), null, null, null, null, List.of())));
	}

	private Optional<Guide.Entry> changeOfKit(PlayerState player)
	{
		return tierToCome().map(kits::get).flatMap(saved -> saved.firstChange(player, BANK_CHEST, guide, client::getItemDefinition));
	}

	private Optional<Step> next()
	{
		return Optional.ofNullable(picked).or(() -> campaign.stillToPlay(filter).stream().map(Entry::getKey).findFirst()).map(campaign::stepOf);
	}

	private Optional<Tier> tierToCome()
	{
		return next().map(step -> campaign.tierOf(step.getKey()));
	}

	/** The step of the clue in hand, not what is left to do after one. */
	private Optional<Step> stepRead()
	{
		return clueInHand.steps().stream().filter(step -> step.getKind() != Step.Kind.PUT_BACK).findFirst();
	}

	private void begin(Step step, boolean isForReal)
	{
		play = new Play(step, isForReal, campaign.entryOf(step.getKey()));
		picked = isForReal ? picked : null;
		moves.forgetTheLastStep();
		firstVersionsWay.forgetTheLastStep();
		recorder.turn(true);
	}

	private void follow(PlayerState player)
	{
		Optional<Step> read = stepRead();
		boolean isStillInHand = !play.isForReal || read.filter(play.step::equals).isPresent();
		if (!isStillInHand)
		{
			seeARealStepGone(read.isPresent());
			return;
		}
		play.wasLoggedOut = false;
		recorder.openFile().filter(play.files::add).ifPresent(another ->
		{
			moves.beginARecording(another, play.step, player);
			save();
		});
		moves.see(player);
		firstVersionsWay.see(player);
		play.flags.see(routes.getAnswer());
		askOnceTheWayIsKnown(player);
		SubStep now = lineForNow();
		play.flags.seeWhetherMarked(now == null ? null : now.getLine(), !player.isBankOpen() && boxFaults.isInViewAndNotMarked());
		if (boxFaults.saysSomethingHasNoName())
		{
			play.flags.raise("The box has no name for what is missing");
		}
		boolean isADropToTake = now != null && now.getTarget() != null && now.getTarget().getGroundItems() != null;
		boolean isUnanswered = !play.isForReal && hasNothingAnsweredTheAct(now, player.getTile());
		Optional<Pretended.Change> change = whatCanBePretended();
		boolean isAnEmotePerformed = isUnanswered && change.filter(Pretended.Change::isBroughtByAnEmote).isPresent();
		if (isADropToTake || isAnEmotePerformed)
		{
			change.ifPresent(play.pretended::make);
		}
		else if (isUnanswered && change.isEmpty() && !isAKill(now) || play.pretended.isOnlyTheTalkToUriLeft(now))
		{
			endByItself();
		}
	}

	private void askOnceTheWayIsKnown(PlayerState player)
	{
		Routes.Answer way = routes.getAnswer();
		if (play.occasion == null && !CampaignFlags.LOADING.contains(way.getWhyNone()))
		{
			play.occasion = new Asks.Occasion(play.step, campaign.tierOf(play.step.getKey()), play.isForReal, way.getRoute(), player.getWorn().keySet());
			play.ask = asks.next(play.occasion, play.asksAnswered).orElse(null);
		}
	}

	/** A logout takes the clue away until it is read again, which ends no step. */
	private void seeARealStepGone(boolean isAnotherRead)
	{
		if (!play.wasLoggedOut)
		{
			end();
		}
		else if (isAnotherRead)
		{
			breakOff();
		}
	}

	/** Null for nothing to do. */
	private SubStep lineForNow()
	{
		return guide.getShown() == null || guide.getShown().getNow() == null ? null : guide.getShown().getNow().getSubStep();
	}

	private Optional<Pretended.Change> whatCanBePretended()
	{
		return play == null || play.isForReal ? Optional.empty() : Optional.ofNullable(lineForNow()).filter(this::isAnActOfTheStep).flatMap(play.pretended::next);
	}

	/** Counted from where the player stands still: a thing far off is walked to first. */
	private boolean hasNothingAnsweredTheAct(SubStep now, WorldPoint tile)
	{
		if (play.clickedAct == null || !play.clickedAct.equals(now))
		{
			play.clickedAct = null;
			return false;
		}
		play.ticksSinceTheClick = tile.equals(play.lastTile) ? play.ticksSinceTheClick + 1 : 0;
		play.lastTile = tile;
		return play.ticksSinceTheClick >= TICKS_WITHOUT_AN_ANSWER;
	}

	private boolean isAnActOfTheStep(SubStep now)
	{
		return now != null && Campaign.actsOf(play.step).anyMatch(now::equals);
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked click)
	{
		if (play == null)
		{
			return;
		}
		ended = null;
		SubStep now = lineForNow();
		if (isAnActOfTheStep(now) && isOnItsThing(now.getTarget(), click.getMenuEntry()))
		{
			play.clickedAct = now;
			play.ticksSinceTheClick = 0;
			play.lastTile = null;
		}
	}

	@Subscribe
	public void onHitsplatApplied(HitsplatApplied hit)
	{
		if (play != null && hit.getHitsplat().isMine())
		{
			play.hitByThePlayer.add(hit.getActor());
		}
	}

	/** No key drops for a mock clue, so the step goes on as if one did. Where the kill is all it asks, it ends. */
	@Subscribe
	public void onActorDeath(ActorDeath death)
	{
		if (play == null || play.isForReal || !play.hitByThePlayer.contains(death.getActor()))
		{
			return;
		}
		SubStep now = lineForNow();
		if (isAnActOfTheStep(now) && isAKill(now) && now.getTarget().getNpcs().contains(((NPC) death.getActor()).getId()))
		{
			whatCanBePretended().ifPresentOrElse(play.pretended::make, this::endByItself);
		}
	}

	private static boolean isAKill(SubStep act)
	{
		return act.getTarget() != null && act.getTarget().getNpcs() != null && "Attack".equals(act.getTarget().getOption());
	}

	/** Not the tab a thing lies in, nor the item before it is used on something. What asks a pick after the click is ended with the button. */
	private boolean isOnItsThing(Target target, MenuEntry entry)
	{
		if (target == null || target.getChoice() != null)
		{
			return false;
		}
		Optional<String> name = Stream.of(target.getSpell(), target.getPrayer(), target.getTrack(), target.getEmote()).filter(Objects::nonNull).findFirst();
		if (name.isPresent())
		{
			return Target.isAnyOf(entry.getTarget(), List.of(name.get())) || Target.isAnyOf(entry.getOption(), List.of(name.get()));
		}
		boolean isInTheWorld = Stream.of(target.getNpcs(), target.getObjects(), target.getGroundItems()).anyMatch(Objects::nonNull);
		List<? extends Clickable> things = isInTheWorld ? targetFinder.getFound() : targetFinder.getParts();
		return things.stream().anyMatch(thing -> thing.isOn(entry) && Target.isAnyOf(entry.getOption(), target.wordsOnTheThing()));
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged change)
	{
		if (play != null && change.getGameState() != GameState.LOGGED_IN && change.getGameState() != GameState.LOADING)
		{
			play.wasLoggedOut = true;
		}
	}

	private void endByItself()
	{
		play.howItEnded = ", ended by itself";
		end();
	}

	/** As a casket would: the clue is gone at the next tick, which the recorder still writes. */
	private void end()
	{
		if (!play.isForReal)
		{
			flagAnEndBeforeTheLastAct();
			mockClue.set(NO_MOCK, stepByKey.keySet());
		}
		if (play.before.getVerdict() != Verdict.PASSED && !play.files.isEmpty())
		{
			recorder.replace(play.earlierFiles);
			play.earlierFiles = List.of();
		}
		ended = play;
		play = null;
		moves.endTheStep();
		firstVersionsWay.endTheStep();
		keep(ended);
	}

	/** Either a mock clue shows no more of the step, or the plugin did not see an act done. */
	private void flagAnEndBeforeTheLastAct()
	{
		SubStep now = lineForNow();
		boolean isAtTheLastAct = now != null && now.getDoneWhen() == null && play.step.getProgram().contains(now);
		if (!isAtTheLastAct)
		{
			play.flags.raise("Ended before the last act, at: " + (now == null ? "nothing in the box" : now.getLine()));
		}
	}

	/** No whole play, so the step comes first again. One with a note is kept with it. */
	private void breakOff()
	{
		if (play == null)
		{
			return;
		}
		if (play.verdict != Verdict.PASSED)
		{
			end();
			return;
		}
		if (!play.isForReal)
		{
			mockClue.set(NO_MOCK, stepByKey.keySet());
			picked = play.step.getKey();
		}
		recorder.breakOff(play.files);
		play = null;
		save();
	}

	private void keep(Play played)
	{
		if (played.verdict == Verdict.CANNOT_BE_PLAYED)
		{
			recorder.breakOff(played.files);
			played.files.clear();
		}
		Entry before = played.before;
		campaign.put(before.toBuilder()
			.verdict(played.verdict)
			.forReal(before.isForReal() || played.isForReal)
			.files(Stream.concat(played.earlierFiles.stream(), played.files.stream()).collect(Collectors.toList()))
			.note(played.note)
			.flags(played.flags.inWords())
			.commit(commit)
			.fingerprint(fingerprint)
			.changed(null)
			.build());
		save();
	}

	private void save()
	{
		CampaignFile toSave = new CampaignFile(seed, play == null ? List.of() : List.copyOf(play.files), new EnumMap<>(kits), campaign.entries(), asks.answers());
		executor.execute(() -> toSave.write(CampaignFile.PATH));
	}

	@Override
	public void change(State to)
	{
		onTheClientThread(() ->
		{
			if (to == state)
			{
				return;
			}
			state = to;
			if (clueInHand.steps().contains(BACK_TO_THE_GUILD))
			{
				HiddenField.set(clueInHand, "steps", List.of());
			}
			if (play == null)
			{
				isRecorderToStop = true;
			}
			else
			{
				breakOff();
				recorder.turn(false);
			}
		});
	}

	@Override
	public void saveKit(Tier tier)
	{
		onTheClientThread(() -> playerReader.state().ifPresent(player ->
		{
			kits.put(tier, new Kit(player.getCarried(), player.getWorn(), spellbookOf(player)));
			save();
		}));
	}

	@Override
	public void finish()
	{
		onTheClientThread(() ->
		{
			if (play != null && !play.isForReal)
			{
				end();
			}
		});
	}

	@Override
	public void pretend()
	{
		onTheClientThread(() -> whatCanBePretended().ifPresent(play.pretended::make));
	}

	@Override
	public void timeEveryMark()
	{
		onTheClientThread(markTool::timeEveryMark);
	}

	@Override
	public void captureEveryMark()
	{
		onTheClientThread(markTool::captureEveryMark);
	}

	/** The picture is of the game as it was when the key was pressed, not once the note is written. */
	private void askForANote()
	{
		onTheClientThread(this::takeAPicture);
		SwingUtilities.invokeLater(() ->
		{
			openPanel.run();
			panel.writeANote();
		});
	}

	private void takeAPicture()
	{
		pictured = ended != null ? ended : play;
		if (pictured == null)
		{
			return;
		}
		String recording = pictured.files.stream().findFirst().orElse("not-recorded").replace(".jsonl", "");
		Path file = SCREENSHOTS.resolve(System.currentTimeMillis() + "-" + recording + ".png");
		drawManager.requestNextFrameListener(frame -> executor.execute(() -> write(frame, file)));
	}

	private static void write(Image frame, Path file)
	{
		try
		{
			Files.createDirectories(file.getParent());
			ImageIO.write(ImageUtil.bufferedImageFromImage(frame), "png", file.toFile());
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The screenshot " + file + " cannot be written", e);
		}
	}

	@Override
	public void failed(String note)
	{
		onTheClientThread(() ->
		{
			if (pictured == null || pictured != (ended != null ? ended : play))
			{
				takeAPicture();
			}
			pictured = null;
		});
		judge(Verdict.FAILED, note);
		SwingUtilities.invokeLater(client.getCanvas()::requestFocusInWindow);
	}

	@Override
	public void cannotBePlayed(String note)
	{
		judge(Verdict.CANNOT_BE_PLAYED, note);
	}

	private void judge(Verdict verdict, String note)
	{
		onTheClientThread(() ->
		{
			Play judged = ended != null ? ended : play;
			if (judged == null)
			{
				return;
			}
			judged.verdict = verdict;
			judged.note = note;
			if (judged == ended)
			{
				keep(ended);
			}
			else if (verdict == Verdict.CANNOT_BE_PLAYED && !play.isForReal)
			{
				end();
			}
		});
	}

	@Override
	public void answer(String ask, Asks.Said said, String note)
	{
		onTheClientThread(() ->
		{
			if (askShown().filter(shown -> shown.getId().equals(ask)).isEmpty())
			{
				return;
			}
			Play asked = state == State.PAUSED ? null : playAsked();
			asks.put(new Asks.Answer(ask, said, note, asked == null ? null : asked.step.getKey(), LocalDate.now().toString(), commit));
			if (asked != null)
			{
				asked.asksAnswered.add(ask);
				asked.ask = asks.next(asked.occasion, asked.asksAnswered).orElse(null);
			}
			save();
		});
	}

	private Optional<Ask> askShown()
	{
		return state == State.PAUSED ? asks.nextOfASitting() : Optional.ofNullable(playAsked()).map(asked -> asked.ask);
	}

	/** The step that ended for as long as its ask is open. Null for none. */
	private Play playAsked()
	{
		return ended != null && ended.ask != null ? ended : play;
	}

	@Override
	public void find(String typed)
	{
		onTheClientThread(() -> this.typed = typed);
	}

	@Override
	public void pick(String key)
	{
		onTheClientThread(() ->
		{
			if (!campaign.canBePlayed(campaign.entryOf(key)))
			{
				return;
			}
			if (state == State.RUNNING)
			{
				breakOff();
			}
			picked = key;
		});
	}

	@Override
	public void filter(Tier tier, Step.Kind type)
	{
		onTheClientThread(() -> filter = new Filter(tier, type));
	}

	/** Nothing is changed before the saved campaign is read. */
	private void onTheClientThread(Runnable change)
	{
		clientThread.invokeLater(() ->
		{
			if (campaign != null)
			{
				change.run();
				show();
			}
		});
	}

	/** Only while a step is left to play. */
	private Optional<Telling> whatKeepsFromSetting(PlayerState player)
	{
		if (askShown().isPresent())
		{
			return Optional.of(new Telling("Answer \"Look for\"", "The next step is set once it is answered."));
		}
		if (isOnASpecialWorld())
		{
			return Optional.of(new Telling("Go to a normal world", "This is a special world: no clue is set and nothing is recorded."));
		}
		Tier tier = tierToCome().orElseThrow();
		Kit kit = kits.get(tier);
		if (kit == null)
		{
			return Optional.of(new Telling("Save your " + inWords(tier) + " kit",
				"Put on and carry what every " + inWords(tier) + " step is to start with. Then pause, and press the button."));
		}
		if (spellbookOf(player) != kit.getSpellbook())
		{
			return Optional.of(new Telling("Change your spellbook", "Your " + inWords(tier) + " kit has the " + inWords(kit.getSpellbook()) + " one."));
		}
		if (putBackAfterTheMock(player).isPresent())
		{
			return Optional.of(new Telling("Put the gear back", "The box shows its STASH unit. To skip it, go to the Crafting Guild."));
		}
		if (!isAtTheGuild(player))
		{
			return Optional.of(new Telling("Go to the Crafting Guild", "The next step is set there, with the bank closed."));
		}
		Optional<Telling> kitToPutRight = changeOfKit(player).map(change -> new Telling("Put your " + inWords(tier) + " kit right", inWords(change, player)));
		if (kitToPutRight.isPresent())
		{
			return kitToPutRight;
		}
		return player.isBankOpen() ? Optional.of(new Telling("Close the bank", "The next step is set once the bank is closed.")) : Optional.empty();
	}

	private static Transport.Spellbook spellbookOf(PlayerState player)
	{
		return Transport.Spellbook.values()[player.varbit(VarbitID.SPELLBOOK)];
	}

	private static boolean isAtTheGuild(PlayerState player)
	{
		return player.getTile() != null && player.getTile().distanceTo(CRAFTING_GUILD) <= AT_THE_GUILD;
	}

	private String inWords(Guide.Entry change, PlayerState player)
	{
		boolean isBankSeen = change.getWhere() == Guide.Where.BANK && player.getStored().containsKey(Remembered.Storage.BANK);
		return change.getSubStep().getLine() + " " + change.getPictures().stream()
			.map(picture -> client.getItemDefinition(picture.getItem()).getName()
				+ (isBankSeen && !player.getStored().get(Remembered.Storage.BANK).getItems().containsKey(picture.getItem()) ? " (not in your bank)" : ""))
			.collect(Collectors.joining(", "));
	}

	private boolean isOnASpecialWorld()
	{
		return RuneScapeProfileType.getCurrent(client) != RuneScapeProfileType.STANDARD;
	}

	private Telling telling()
	{
		if (state == State.PAUSED)
		{
			return new Telling("Paused", (picked == null ? "" : "First once it runs: " + campaign.wordsOf(picked) + "\n") + kitsInWords());
		}
		Optional<PlayerState> player = playerReader.state();
		if (client.getGameState() != GameState.LOGGED_IN || player.isEmpty())
		{
			return new Telling("Log in", "Nothing is set or recorded before.");
		}
		if (play != null)
		{
			boolean isToBeReadAgain = play.isForReal && play.wasLoggedOut;
			return new Telling(isOnASpecialWorld() ? "Go to a normal world" : isToBeReadAgain ? "Read the clue again" : play.isForReal ? "Play the clue you read" : "Play the step",
				"Recording: " + recorder.inWords());
		}
		if (state == State.REAL_CLUES)
		{
			return new Telling("Read a clue", "Whatever clue you read is recorded.");
		}
		return next().isEmpty() ? new Telling("No step is left", "Every step of this tier and type was played.")
			: whatKeepsFromSetting(player.get()).orElse(new Telling("Wait a tick", "The next step is being set."));
	}

	private String kitsInWords()
	{
		return kits.isEmpty() ? "No kit is saved yet." : "Saved kits:\n" + kits.entrySet().stream()
			.map(saved -> CampaignPanel.inWords(saved.getKey()) + ": " + saved.getValue().getWorn().size() + " worn, " + saved.getValue().getCarried().size() + " carried")
			.collect(Collectors.joining("\n"));
	}

	private void show()
	{
		List<Entry> stillToPlay = campaign.stillToPlay(filter);
		int putBack = campaign.count(filter, entry -> entry.getVerdict() == Verdict.PUT_BACK);
		Telling telling = telling();
		Play onTheCard = ended != null ? ended : play;
		Shown shown = Shown.builder()
			.state(state)
			.now(telling.getNow())
			.tierToCome(tierToCome().orElse(null))
			.why(telling.getWhy())
			.step(onTheCard == null ? null : rowOf(onTheCard))
			.stepEnded(ended != null)
			.whyAgain(onTheCard == null || onTheCard == ended ? null : whyAgain(onTheCard.before))
			.toPretend(whatCanBePretended().map(Pretended.Change::getWords).orElse(null))
			.flags(onTheCard == null ? List.of() : onTheCard.flags.inWords())
			.measured(onTheCard == null ? List.of() : moves.getPieces())
			.ways(onTheCard == null ? null : firstVersionsWay.besideThePlugins().orElse(null))
			.ask(askShown().orElse(null))
			.marksInWords(markTool.inWords())
			.played(campaign.count(filter, entry -> entry.getVerdict() == Verdict.PASSED))
			.playedForReal(campaign.count(filter, entry -> entry.getVerdict() == Verdict.PASSED && entry.isForReal()))
			.failed(campaign.count(filter, entry -> entry.getVerdict() == Verdict.FAILED))
			.cannotBePlayed(campaign.count(filter, entry -> entry.getVerdict() == Verdict.CANNOT_BE_PLAYED))
			.putBack(putBack)
			.putBackOutsideTheFilter(campaign.count(EVERY_STEP, entry -> entry.getVerdict() == Verdict.PUT_BACK) - putBack)
			.left(stillToPlay.size() - putBack)
			.found(typed.isBlank() ? null : campaign.find(typed).stream().map(this::rowOf).collect(Collectors.toList()))
			.toCome(stillToPlay.stream()
				.filter(entry -> play == null || !entry.getKey().equals(play.step.getKey()))
				.limit(TO_COME_SHOWN)
				.map(this::rowOf)
				.collect(Collectors.toList()))
			.build();
		SwingUtilities.invokeLater(() -> panel.show(shown));
	}

	/** Null for a step that was not put back, or not by the campaign. */
	private static String whyAgain(Entry before)
	{
		if (before.getChanged() != null)
		{
			return before.getChanged();
		}
		boolean hadFailed = before.getVerdict() == Verdict.PUT_BACK && before.getNote() != null;
		return hadFailed ? "It failed: " + before.getNote() : null;
	}

	private Row rowOf(Play shown)
	{
		String key = shown.step.getKey();
		boolean isJudged = shown == ended || shown.verdict != Verdict.PASSED;
		return new Row(key, campaign.wordsOf(key), whatItIs(key) + (isJudged ? ": " + inWords(shown.verdict) + shown.howItEnded : ""));
	}

	private Row rowOf(Entry entry)
	{
		String key = entry.getKey();
		String howItStands = !campaign.canBePlayed(entry) ? ": not guided yet" : entry.getVerdict() == null ? "" : ": " + inWords(entry.getVerdict());
		return new Row(key, campaign.wordsOf(key), whatItIs(key) + howItStands);
	}

	/** "Easy, cryptic, 19850", the last where the scroll has an item of its own. */
	private String whatItIs(String key)
	{
		return CampaignPanel.inWords(campaign.tierOf(key)) + ", " + inWords(campaign.stepOf(key).getKind()) + (key.matches("\\d+") ? ", " + key : "");
	}

	private static String inWords(Enum<?> choice)
	{
		return CampaignPanel.inWords(choice).toLowerCase();
	}

	@Value
	private static class Telling
	{
		String now;
		String why;
	}

	/** One step from its begin to its end. */
	private static final class Play
	{
		private final Step step;
		private final boolean isForReal;
		private final Entry before;
		private final Pretended pretended;
		private final Set<String> files = new LinkedHashSet<>();
		/** Of the plays before this one, as far as they are kept beside its own. */
		private List<String> earlierFiles;
		private final CampaignFlags flags = new CampaignFlags();
		private Verdict verdict = Verdict.PASSED;
		private String note;
		private String howItEnded = "";
		private boolean wasLoggedOut;
		private final Set<Actor> hitByThePlayer = new HashSet<>();

		/** The act of the step whose thing was clicked last, until the line is another. Null for none. */
		private SubStep clickedAct;
		private int ticksSinceTheClick;
		private WorldPoint lastTile;

		/** Null until the way is known. */
		private Asks.Occasion occasion;
		/** Null for none. */
		private Ask ask;
		private final Set<String> asksAnswered = new HashSet<>();

		private Play(Step step, boolean isForReal, Entry before)
		{
			this.step = step;
			this.isForReal = isForReal;
			this.before = before;
			earlierFiles = before.getFiles();
			pretended = new Pretended(step);
		}
	}
}
