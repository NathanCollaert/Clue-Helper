package com.cluehelper.campaign;

import com.cluehelper.model.*;
import com.formdev.flatlaf.FlatClientProperties;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.*;
import java.util.*;
import java.util.stream.Stream;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.*;
import lombok.*;
import net.runelite.client.ui.*;
import net.runelite.client.ui.components.*;

/** The campaign's own panel in the sidebar: the step in hand, what is wrong with it, and which step comes next. For the Swing thread. */
class CampaignPanel extends PluginPanel
{
	static final int EDGE = 8;
	static final int GAP = 4;
	static final int TEXT_WIDTH = PluginPanel.PANEL_WIDTH - 4 * EDGE;
	private static final int NOTE_LINES = 3;
	private static final int FOUND_AT_MOST = 6;
	private static final String EVERY_TIER = "Every tier";
	private static final String EVERY_TYPE = "Every type";

	@RequiredArgsConstructor
	enum State
	{
		PAUSED("Paused"), RUNNING("Running"), REAL_CLUES("Real clues");

		private final String words;
	}

	/** What the panel asks of the campaign. */
	interface Controls
	{
		void change(State state);

		/** Takes what the player has on them as what every step of the tier starts with. */
		void saveKit(Tier tier);

		void finish();

		/** Leaves a mocked step for the next start of the client, with nothing kept of it. */
		void skip();

		/** Has a mocked step go on as if the game had answered. */
		void pretend();

		void failed(String note);

		void cannotBePlayed(String note);

		/** @param note what was seen instead, null where nothing was typed */
		void answer(String ask, Asks.Said said, String note);

		void find(String typed);

		void pick(String key);

		/** Null for every tier, or for every type. */
		void filter(Tier tier, Step.Kind type);

		void timeEveryMark();

		void captureEveryMark();
	}

	@Value
	static class Row
	{
		String key;
		/** What the clue says, or its tile. */
		String words;
		/** Its tier and type, and how it stands. */
		String about;
	}

	/** What is still to play of some steps. None is counted twice. */
	@Value
	static class StillToPlay
	{
		int putBack;
		int left;
		int skipped;

		private String inWords()
		{
			return putBack + " to play again, " + left + " left" + (skipped == 0 ? "" : ", " + skipped + " skipped");
		}
	}

	@Value
	@Builder
	static class Shown
	{
		State state;
		/** What the player does now, and why nothing is set while that is so. */
		String now;
		String why;
		/** Of the step that is set next. Null for none. */
		Tier tierToCome;
		/** The step in hand. Null for none. */
		Row step;
		/** What to look at in a step that was put back. Null for nothing. */
		String whyAgain;
		/** The words of the button that has the step go on. Null for nothing to pretend. */
		String toPretend;
		@Builder.Default
		List<String> flags = List.of();
		int played;
		int playedForReal;
		int failed;
		int cannotBePlayed;
		int putBackOutsideTheFilter;
		@Builder.Default
		StillToPlay stillToPlay = new StillToPlay(0, 0, 0);
		/** The step in hand's, else the next one's. Null for none, and where only one tier is played. */
		Tier tierPlayed;
		/** Null with the tier. */
		StillToPlay stillToPlayOfTheTier;
		/** Null while nothing is typed. */
		List<Row> found;
		@Builder.Default
		List<Row> toCome = List.of();
		/** The pieces of the step on the card, in the order they ended. */
		@Builder.Default
		List<Measured> measured = List.of();
		/** Null until the first version is asked. */
		Ways ways;
		/** Null for nothing to look at. */
		Ask ask;
		/** Null before a mark was timed or captured. */
		String marksInWords;
	}

	private final Controls controls;
	private final Map<State, JToggleButton> stateButtons = new EnumMap<>(State.class);
	private final WrappedText now = new WrappedText(FontManager.getRunescapeBoldFont(), ColorScheme.BRAND_ORANGE);
	private final WrappedText why = new WrappedText(FontManager.getRunescapeSmallFont(), ColorScheme.LIGHT_GRAY_COLOR);
	private final JButton saveKit = new JButton("Save what I have on me");
	private final JComboBox<Object> kitTier = new JComboBox<>(Tier.values());
	private final JComponent saveKitFor = inAColumn(small("The kit you start a tier's steps with"), kitTier, saveKit);
	private final Column stepCard = card();
	private final WrappedText stepWords = new WrappedText(FontManager.getRunescapeFont(), Color.WHITE);
	private final JLabel stepAbout = small("");
	private final WrappedText flags = new WrappedText(FontManager.getRunescapeSmallFont(), ColorScheme.PROGRESS_INPROGRESS_COLOR);
	private final WrappedText whyAgain = new WrappedText(FontManager.getRunescapeSmallFont(), ColorScheme.BRAND_ORANGE);
	private final JButton pretend = new JButton();
	private final JButton finish = new JButton("Finish");
	private final JButton skip = new JButton("Skip for now");
	private final JTextArea note = noteField(NOTE_LINES);
	private final JButton failed = new JButton("Failed");
	private final JButton cannotBePlayed = new JButton("Cannot be played");
	private final AskCard ask;
	private final LastMoveCard lastMove = new LastMoveCard();
	private final WayCards ways = new WayCards();
	private final IconTextField search = new IconTextField();
	private final Column found = new Column(0);
	private final JComboBox<Object> tier = new JComboBox<>(withFirst(EVERY_TIER, Arrays.stream(Tier.values())));
	private final JComboBox<Object> type = new JComboBox<>(withFirst(EVERY_TYPE,
		Arrays.stream(Step.Kind.values()).filter(kind -> kind != Step.Kind.PUT_BACK)));
	private final ThinProgressBar progress = new ThinProgressBar();
	private final JLabel playedLine = small("");
	private final JLabel notPlayedLine = small("");
	private final JLabel leftLine = small("");
	private final WrappedText leftOfTheTierLine = smallText("");
	private final WrappedText elsewhereLine = smallText("");
	private final Column toCome = new Column(0);
	private final WrappedText marks = smallText("");

	private Shown shown;

	CampaignPanel(Controls controls)
	{
		this.controls = controls;
		ask = new AskCard(controls);
		setLayout(new BorderLayout());
		setBorder(new EmptyBorder(EDGE, EDGE, EDGE, EDGE));
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		showInWords(kitTier);
		saveKit.addActionListener(event -> controls.saveKit(picked(kitTier, Tier.class)));
		fillStepCard();
		Column parts = new Column(EDGE);
		parts.put(inAColumn(small("Play one clue: its words, key, item id or tile"), searchField(), found));
		parts.put(filters());
		parts.put(inAColumn(progress, playedLine, notPlayedLine, leftLine, leftOfTheTierLine, elsewhereLine));
		parts.put(inAColumn(small("To come"), toCome));
		parts.put(stateButtons());
		parts.put(inAColumn(now, why, saveKitFor));
		parts.put(stepCard);
		parts.put(ask);
		parts.put(lastMove);
		parts.put(ways);
		parts.put(inAColumn(small("The marks on what is near you"), button("Time every mark", controls::timeEveryMark),
			button("Capture every mark", controls::captureEveryMark), marks));
		add(parts, BorderLayout.NORTH);
	}

	void show(Shown toShow)
	{
		if (toShow.equals(shown))
		{
			return;
		}
		if (toShow.getTierToCome() != null && (shown == null || toShow.getTierToCome() != shown.getTierToCome()))
		{
			kitTier.setSelectedItem(toShow.getTierToCome());
		}
		shown = toShow;
		stateButtons.forEach((state, button) -> button.setSelected(state == toShow.getState()));
		now.setText(toShow.getNow());
		why.setText(toShow.getWhy());
		why.setVisible(toShow.getWhy() != null);
		saveKitFor.setVisible(toShow.getState() == State.PAUSED);
		showStep();
		ask.show(toShow.getAsk());
		lastMove.show(toShow.getMeasured());
		ways.show(toShow.getWays());
		showRows(found, toShow.getFound(), true);
		showRows(toCome, toShow.getToCome(), false);
		showCounts();
		marks.setText(toShow.getMarksInWords());
		marks.setVisible(toShow.getMarksInWords() != null);
		revalidate();
		repaint();
	}

	private void showStep()
	{
		Row step = shown.getStep();
		stepCard.setVisible(step != null);
		if (step == null)
		{
			return;
		}
		stepWords.setText(step.getWords());
		stepAbout.setText(step.getAbout());
		whyAgain.setText("To play again.\n" + shown.getWhyAgain());
		whyAgain.setVisible(shown.getWhyAgain() != null);
		flags.setText(String.join("\n", shown.getFlags()));
		flags.setVisible(!shown.getFlags().isEmpty());
		pretend.setText(shown.getToPretend());
		pretend.setVisible(shown.getToPretend() != null);
		finish.setVisible(shown.getState() == State.RUNNING);
		skip.setVisible(shown.getState() == State.RUNNING);
	}

	private void showRows(Column list, List<Row> rows, boolean canBePicked)
	{
		list.removeAll();
		if (rows == null)
		{
			return;
		}
		rows.stream().limit(FOUND_AT_MOST).forEach(row -> list.put(line(row, canBePicked)));
		if (rows.size() > FOUND_AT_MOST)
		{
			list.put(small("and " + (rows.size() - FOUND_AT_MOST) + " more: type more of it"));
		}
		if (rows.isEmpty())
		{
			list.put(small(canBePicked ? "No step has this" : "None left"));
		}
	}

	private void showCounts()
	{
		int done = shown.getPlayed() + shown.getFailed() + shown.getCannotBePlayed();
		StillToPlay stillToPlay = shown.getStillToPlay();
		int all = done + stillToPlay.getPutBack() + stillToPlay.getLeft() + stillToPlay.getSkipped();
		progress.setMaximumValue(Math.max(all, 1));
		progress.setValue(done);
		playedLine.setText(shown.getPlayed() + " of " + all + " passed, " + shown.getPlayedForReal() + " for real");
		notPlayedLine.setText(shown.getFailed() + " failed, " + shown.getCannotBePlayed() + " cannot be played");
		leftLine.setText(stillToPlay.inWords());
		leftOfTheTierLine.setVisible(shown.getTierPlayed() != null);
		if (shown.getTierPlayed() != null)
		{
			leftOfTheTierLine.setText(inWords(shown.getTierPlayed()) + ": " + shown.getStillToPlayOfTheTier().inWords());
		}
		elsewhereLine.setText(shown.getPutBackOutsideTheFilter() + " more to play again in another tier or type");
		elsewhereLine.setVisible(shown.getPutBackOutsideTheFilter() > 0);
	}

	private static JButton button(String words, Runnable act)
	{
		JButton button = new JButton(words);
		button.addActionListener(event -> act.run());
		return button;
	}

	private JComponent stateButtons()
	{
		JPanel buttons = new JPanel(new GridLayout(1, 0, GAP, 0));
		buttons.setOpaque(false);
		ButtonGroup one = new ButtonGroup();
		for (State state : State.values())
		{
			JToggleButton button = new JToggleButton(state.words);
			button.setFont(FontManager.getRunescapeSmallFont());
			button.setMargin(new Insets(GAP, 0, GAP, 0));
			button.putClientProperty(FlatClientProperties.STYLE, Map.of("selectedForeground", ColorScheme.BRAND_ORANGE));
			button.addActionListener(event -> controls.change(state));
			one.add(button);
			buttons.add(button);
			stateButtons.put(state, button);
		}
		return buttons;
	}

	private void fillStepCard()
	{
		pretend.addActionListener(event -> controls.pretend());
		finish.addActionListener(event -> controls.finish());
		finish.setForeground(ColorScheme.BRAND_ORANGE);
		note.getDocument().addDocumentListener(onChange(this::allowAVerdictOnlyWithANote));
		allowAVerdictOnlyWithANote();
		note.addKeyListener(new KeyAdapter()
		{
			@Override
			public void keyPressed(KeyEvent event)
			{
				if (event.getKeyCode() == KeyEvent.VK_ENTER)
				{
					event.consume();
					failed.doClick();
				}
			}
		});
		skip.addActionListener(event -> controls.skip());
		skip.setToolTipText("It comes again once the client is started again");
		failed.addActionListener(event -> controls.failed(takeTheNote()));
		cannotBePlayed.addActionListener(event -> controls.cannotBePlayed(takeTheNote()));
		JPanel verdict = new JPanel(new BorderLayout(GAP, 0));
		verdict.setOpaque(false);
		verdict.add(failed, BorderLayout.WEST);
		verdict.add(cannotBePlayed, BorderLayout.CENTER);
		Stream.of(small("Step in hand"), stepWords, stepAbout, whyAgain, flags, pretend, finish, skip, small("What is wrong, or what is missing"), note, verdict)
			.forEach(stepCard::put);
	}

	private void allowAVerdictOnlyWithANote()
	{
		boolean isTyped = !note.getText().isBlank();
		failed.setEnabled(isTyped);
		cannotBePlayed.setEnabled(isTyped);
	}

	private String takeTheNote()
	{
		String typed = note.getText().trim();
		note.setText("");
		return typed;
	}

	private JComponent searchField()
	{
		search.setIcon(IconTextField.Icon.SEARCH);
		search.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		search.setHoverBackgroundColor(ColorScheme.DARKER_GRAY_HOVER_COLOR);
		search.setPreferredSize(new Dimension(TEXT_WIDTH, 30));
		search.getDocument().addDocumentListener(onChange(() -> controls.find(search.getText())));
		return search;
	}

	private JComponent filters()
	{
		JPanel pickers = new JPanel(new GridLayout(1, 0, GAP, 0));
		pickers.setOpaque(false);
		for (JComboBox<Object> picker : List.of(tier, type))
		{
			showInWords(picker);
			picker.addActionListener(event -> controls.filter(picked(tier, Tier.class), picked(type, Step.Kind.class)));
			pickers.add(picker);
		}
		return pickers;
	}

	private static void showInWords(JComboBox<Object> picker)
	{
		picker.setRenderer((list, choice, index, isSelected, hasFocus) -> small(inWords(choice)));
	}

	private static <T> T picked(JComboBox<Object> picker, Class<T> choice)
	{
		return choice.isInstance(picker.getSelectedItem()) ? choice.cast(picker.getSelectedItem()) : null;
	}

	/** "SKILL_CHALLENGE" as "Skill challenge". */
	static String inWords(Object choice)
	{
		String name = String.valueOf(choice).replace('_', ' ');
		return name.charAt(0) + name.substring(1).toLowerCase();
	}

	private static Object[] withFirst(String first, Stream<?> choices)
	{
		return Stream.concat(Stream.of(first), choices).toArray();
	}

	private JComponent line(Row row, boolean canBePicked)
	{
		JLabel words = new JLabel(row.getWords());
		words.setFont(FontManager.getRunescapeFont());
		words.setForeground(Color.WHITE);
		words.setToolTipText(row.getWords());
		words.setPreferredSize(new Dimension(TEXT_WIDTH, words.getPreferredSize().height));
		JPanel line = inAColumn(words, small(row.getAbout()));
		line.setOpaque(true);
		line.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		line.setBorder(new EmptyBorder(GAP, EDGE, GAP, EDGE));
		if (canBePicked)
		{
			line.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			onClick(words, () -> controls.pick(row.getKey()));
			onClick(line, () -> controls.pick(row.getKey()));
		}
		return line;
	}

	private static void onClick(JComponent clicked, Runnable act)
	{
		clicked.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent event)
			{
				act.run();
			}
		});
	}

	static DocumentListener onChange(Runnable act)
	{
		return new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent event)
			{
				act.run();
			}

			@Override
			public void removeUpdate(DocumentEvent event)
			{
				act.run();
			}

			@Override
			public void changedUpdate(DocumentEvent event)
			{
				act.run();
			}
		};
	}

	static Column card()
	{
		Column card = new Column(GAP);
		asACard(card);
		return card;
	}

	static void asACard(Column column)
	{
		column.setOpaque(true);
		column.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		column.setBorder(new EmptyBorder(EDGE, EDGE, EDGE, EDGE));
	}

	static JTextArea noteField(int lines)
	{
		JTextArea field = new JTextArea(lines, 1);
		field.setLineWrap(true);
		field.setWrapStyleWord(true);
		field.setBorder(new EmptyBorder(GAP, GAP, GAP, GAP));
		field.setBackground(ColorScheme.DARK_GRAY_COLOR);
		field.setForeground(Color.WHITE);
		field.setMinimumSize(field.getPreferredSize());
		return field;
	}

	private static JPanel inAColumn(JComponent... parts)
	{
		Column column = new Column(GAP);
		Stream.of(parts).forEach(column::put);
		return column;
	}

	static JLabel small(String words)
	{
		JLabel label = new JLabel(words);
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		return label;
	}

	static WrappedText smallText(String words)
	{
		WrappedText text = new WrappedText(FontManager.getRunescapeSmallFont(), ColorScheme.LIGHT_GRAY_COLOR);
		text.setText(words);
		return text;
	}

	/** Parts under each other over the whole width. A part that is hidden leaves no gap. */
	static class Column extends JPanel
	{
		private final GridBagConstraints wholeWidth = new GridBagConstraints();

		Column(int gap)
		{
			super(new GridBagLayout());
			setOpaque(false);
			wholeWidth.gridwidth = GridBagConstraints.REMAINDER;
			wholeWidth.weightx = 1;
			wholeWidth.fill = GridBagConstraints.HORIZONTAL;
			wholeWidth.insets = new Insets(0, 0, gap, 0);
		}

		void put(JComponent part)
		{
			add(part, wholeWidth);
		}
	}

	/** Text over as many lines as it needs at its width. */
	static final class WrappedText extends JTextArea
	{
		private final int width;

		/** At the panel's width. */
		WrappedText(Font font, Color color)
		{
			this(font, color, TEXT_WIDTH);
		}

		WrappedText(Font font, Color color, int width)
		{
			this.width = width;
			setFont(font);
			setForeground(color);
			setOpaque(false);
			setEditable(false);
			setFocusable(false);
			setLineWrap(true);
			setWrapStyleWord(true);
			setBorder(null);
		}

		@Override
		public Dimension getPreferredSize()
		{
			if (getWidth() == 0)
			{
				setSize(width, Short.MAX_VALUE);
			}
			return new Dimension(width, super.getPreferredSize().height);
		}
	}
}
