package com.cluehelper.campaign;

import com.cluehelper.campaign.CampaignPanel.*;
import com.cluehelper.campaign.Measured.*;
import java.awt.Color;
import java.util.*;
import java.util.stream.*;
import net.runelite.client.ui.*;

/** What the last move of the step in hand took beside what it is priced at. For the Swing thread. */
class LastMoveCard extends Column
{
	private static final Set<Kind> MOVES = EnumSet.of(Kind.MOVE, Kind.WHOLE_MOVE, Kind.CROSSING, Kind.DOORWAY, Kind.BANK_STOP, Kind.ACT_OF_A_MOVE);

	LastMoveCard()
	{
		super(CampaignPanel.GAP);
		CampaignPanel.asACard(this);
	}

	/** @param pieces of the step in hand, in the order they ended */
	void show(List<Measured> pieces)
	{
		removeAll();
		Optional<Measured> last = pieces.stream().filter(piece -> MOVES.contains(piece.getKind())).reduce((before, after) -> after);
		setVisible(last.isPresent());
		last.ifPresent(move -> show(move, pieces.stream()
			.takeWhile(piece -> piece != move).reduce((before, after) -> after).filter(piece -> piece.getKind() == Kind.OPENING)));
	}

	private void show(Measured move, Optional<Measured> opening)
	{
		put(CampaignPanel.small("Last move"));
		put(text(nameOf(move), Color.WHITE));
		if (move.getNotMeasured() == null)
		{
			put(text(Measured.inTicks(move.getHalfTicks()) + " ticks" + priceOf(move), colourOf(move)));
		}
		opening.ifPresent(before -> put(CampaignPanel.smallText("Opened in " + Measured.inTicks(before.getHalfTicks()) + priceOf(before) + ".")));
		aboutLines(move).forEach(line -> put(CampaignPanel.smallText(line)));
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

	private static String nameOf(Measured move)
	{
		return move.getKind() == Kind.DOORWAY ? "Doorway" : move.getKind() == Kind.BANK_STOP ? "Bank stop" : move.getWhat();
	}

	private static Color colourOf(Measured piece)
	{
		return piece.differsFromItsPrice() ? ColorScheme.PROGRESS_INPROGRESS_COLOR : piece.getNotMeasured() != null ? ColorScheme.LIGHT_GRAY_COLOR.darker() : Color.WHITE;
	}

	private static WrappedText text(String words, Color color)
	{
		WrappedText text = new WrappedText(FontManager.getRunescapeFont(), color);
		text.setText(words);
		return text;
	}
}
