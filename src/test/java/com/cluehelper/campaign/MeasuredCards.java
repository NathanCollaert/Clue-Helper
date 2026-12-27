package com.cluehelper.campaign;

import com.cluehelper.campaign.CampaignPanel.*;
import com.cluehelper.campaign.Measured.*;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.util.*;
import java.util.stream.*;
import javax.swing.*;
import net.runelite.client.ui.*;

/** What the pieces of the step took beside what they are priced at: the last move, and all of them. For the Swing thread. */
class MeasuredCards extends Column
{
	private static final int NUMBER_WIDTH = 40;
	private static final Set<Kind> MOVES = EnumSet.of(Kind.MOVE, Kind.WHOLE_MOVE, Kind.CROSSING, Kind.DOORWAY, Kind.BANK_STOP, Kind.ACT_OF_A_MOVE);
	private static final Map<Kind, String> NAMES = Map.of(Kind.OPENING, "Opening it", Kind.DOORWAY, "Doorway", Kind.WALK, "Walk", Kind.BANK_STOP, "Bank stop", Kind.WHOLE_ROUTE, "Whole route");

	private final Column lastMove = CampaignPanel.card();
	private final Column thisStep = CampaignPanel.card();

	MeasuredCards()
	{
		super(CampaignPanel.EDGE);
		put(lastMove);
		put(thisStep);
	}

	void show(List<Measured> pieces, boolean isStepEnded)
	{
		setVisible(!pieces.isEmpty());
		lastMove.removeAll();
		thisStep.removeAll();
		Optional<Measured> last = pieces.stream().filter(piece -> MOVES.contains(piece.getKind())).reduce((before, after) -> after);
		lastMove.setVisible(last.isPresent() && !isStepEnded);
		last.ifPresent(move -> showLastMove(move, pieces.stream()
			.takeWhile(piece -> piece != move).reduce((before, after) -> after).filter(piece -> piece.getKind() == Kind.OPENING)));
		showThisStep(pieces);
	}

	private void showLastMove(Measured move, Optional<Measured> opening)
	{
		lastMove.put(CampaignPanel.small("Last move"));
		lastMove.put(text(nameOf(move), Color.WHITE));
		if (move.getNotMeasured() == null)
		{
			lastMove.put(text(Measured.inTicks(move.getHalfTicks()) + " ticks" + priceOf(move), colourOf(move)));
		}
		opening.ifPresent(before -> lastMove.put(smallText("Opened in " + Measured.inTicks(before.getHalfTicks()) + priceOf(before) + ".")));
		aboutLines(move).forEach(line -> lastMove.put(smallText(line)));
	}

	private static String priceOf(Measured piece)
	{
		return piece.getPricedAt() == null ? "" : ", priced " + Measured.inTicks(piece.getPricedAt());
	}

	private static List<String> aboutLines(Measured move)
	{
		if (move.getNotMeasured() != null)
		{
			return List.of("Not measured: " + move.getNotMeasured());
		}
		String landed = move.getTicksToTheLanding() == null ? "" : "Landed after " + move.getTicksToTheLanding() + ". ";
		String howFree = !move.isAboutBeingFree() ? "" : move.isClickedThrough() ? "Clicked through."
			: "Not clicked through: counted to the animation's end, so it corrects no price.";
		String stalls = move.getStalls().entrySet().stream()
			.map(stall -> CampaignPanel.inWords(stall.getKey()).toLowerCase() + " " + stall.getValue().size())
			.collect(Collectors.joining(", "));
		return Stream.of(landed + howFree, stalls.isEmpty() ? "" : "Stalls: " + stalls + ".")
			.filter(line -> !line.isEmpty()).collect(Collectors.toList());
	}

	private void showThisStep(List<Measured> pieces)
	{
		thisStep.put(row(CampaignPanel.small("This step"), CampaignPanel.small("ticks"), CampaignPanel.small("priced")));
		pieces.stream().filter(piece -> !isOnlyStanding(piece)).forEach(piece -> thisStep.put(rowOf(piece)));
		int still = pieces.stream().filter(piece -> piece.getKind() == Kind.WALK).mapToInt(piece -> piece.ticksOf(Stall.STANDING_STILL)).sum();
		boolean isOneInBrackets = pieces.stream().anyMatch(MeasuredCards::isInBrackets);
		thisStep.put(smallText("Standing still: " + still + ", not counted." + (isOneInBrackets ? " In brackets: corrects no price." : "")));
	}

	private static boolean isOnlyStanding(Measured piece)
	{
		return piece.getKind() == Kind.WALK && piece.getHalfTicks() == 0;
	}

	private static boolean isInBrackets(Measured piece)
	{
		return piece.getNotMeasured() == null && piece.getPricedAt() != null && !piece.correctsAPrice();
	}

	private static JPanel rowOf(Measured piece)
	{
		String inTicks = Measured.inTicks(piece.getHalfTicks());
		JLabel name = CampaignPanel.small(nameOf(piece));
		name.setToolTipText(nameOf(piece));
		JLabel measured = CampaignPanel.small(piece.getNotMeasured() != null ? "-" : isInBrackets(piece) ? "(" + inTicks + ")" : inTicks);
		Stream.of(name, measured).forEach(label -> label.setForeground(colourOf(piece)));
		return row(name, measured, CampaignPanel.small(piece.getPricedAt() == null ? "" : Measured.inTicks(piece.getPricedAt())));
	}

	private static String nameOf(Measured piece)
	{
		if (piece.getKind() == Kind.WALK && piece.getWhat() != null)
		{
			return "Walk " + piece.getWhat();
		}
		return NAMES.getOrDefault(piece.getKind(), (piece.getKind() == Kind.PUT_ON ? "Put on " : "") + piece.getWhat());
	}

	private static Color colourOf(Measured piece)
	{
		return piece.differsFromItsPrice() ? ColorScheme.PROGRESS_INPROGRESS_COLOR : piece.getNotMeasured() != null ? ColorScheme.LIGHT_GRAY_COLOR.darker() : Color.WHITE;
	}

	private static JPanel row(JLabel name, JLabel measured, JLabel price)
	{
		JPanel row = new JPanel(new GridBagLayout());
		row.setOpaque(false);
		name.setPreferredSize(new Dimension(1, name.getPreferredSize().height));
		GridBagConstraints wide = new GridBagConstraints();
		wide.weightx = 1;
		wide.fill = GridBagConstraints.HORIZONTAL;
		row.add(name, wide);
		for (JLabel number : List.of(measured, price))
		{
			number.setHorizontalAlignment(SwingConstants.RIGHT);
			number.setPreferredSize(new Dimension(NUMBER_WIDTH, number.getPreferredSize().height));
			row.add(number);
		}
		return row;
	}

	private static WrappedText text(String words, Color color)
	{
		WrappedText text = new WrappedText(FontManager.getRunescapeFont(), color);
		text.setText(words);
		return text;
	}

	private static WrappedText smallText(String words)
	{
		WrappedText text = new WrappedText(FontManager.getRunescapeSmallFont(), ColorScheme.LIGHT_GRAY_COLOR);
		text.setText(words);
		return text;
	}
}
