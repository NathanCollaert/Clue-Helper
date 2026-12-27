package com.cluehelper.campaign;

import com.cluehelper.campaign.CampaignPanel.*;
import com.cluehelper.campaign.Ways.*;
import java.awt.Color;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.util.List;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.*;

/** How the plugin goes to the step, how its first version would, and what that one was signed off to show there. For the Swing thread. */
class WayCards extends Column
{
	private static final int NUMBER_WIDTH = 32;

	private final Column thePlugins = CampaignPanel.card();
	private final Column theFirstVersions = CampaignPanel.card();
	private final Column signedOff = CampaignPanel.card();

	WayCards()
	{
		super(CampaignPanel.EDGE);
		List.of(thePlugins, theFirstVersions, signedOff).forEach(this::put);
	}

	/** @param ways null for nothing to show yet */
	void show(Ways ways)
	{
		setVisible(ways != null);
		if (ways == null)
		{
			return;
		}
		showWay(thePlugins, "Clue Helper's way", ways.getThePlugins());
		showWay(theFirstVersions, "First version's way", ways.getTheFirstVersions());
		if (ways.getAbout() != null && !ways.getAbout().isEmpty())
		{
			theFirstVersions.put(CampaignPanel.smallText(ways.getAbout()));
		}
		showSignedOff(ways.getSignedOff());
	}

	private static void showWay(Column card, String heading, Way way)
	{
		card.removeAll();
		JLabel total = new JLabel(way.isThere() ? Measured.inTicks(way.getHalfTicks()) : "");
		total.setFont(FontManager.getRunescapeBoldFont());
		total.setForeground(ColorScheme.BRAND_ORANGE);
		card.put(row(CampaignPanel.small(heading), total));
		Column legs = new Column(0);
		way.getLegs().forEach(leg -> legs.put(rowOf(leg)));
		legs.setVisible(way.isThere());
		card.put(legs);
		if (way.getWords() != null)
		{
			WrappedText words = CampaignPanel.smallText(way.getWords());
			words.setForeground(way.isThere() ? ColorScheme.LIGHT_GRAY_COLOR : Color.WHITE);
			card.put(words);
		}
	}

	private static JPanel rowOf(Leg leg)
	{
		WrappedText words = new WrappedText(FontManager.getRunescapeSmallFont(), Color.WHITE, CampaignPanel.TEXT_WIDTH - NUMBER_WIDTH);
		words.setText(leg.getWords());
		JPanel row = row(words, CampaignPanel.small(Measured.inTicks(leg.getHalfTicks())));
		row.setBorder(new EmptyBorder(1, 0, 1, 0));
		return row;
	}

	private static JPanel row(JComponent words, JLabel number)
	{
		JPanel row = new JPanel(new GridBagLayout());
		row.setOpaque(false);
		GridBagConstraints left = new GridBagConstraints();
		left.weightx = 1;
		left.anchor = GridBagConstraints.NORTHWEST;
		row.add(words, left);
		GridBagConstraints right = new GridBagConstraints();
		right.anchor = GridBagConstraints.NORTHEAST;
		row.add(number, right);
		return row;
	}

	private void showSignedOff(List<SignedOff.Line> lines)
	{
		signedOff.removeAll();
		signedOff.setVisible(lines != null);
		if (lines == null)
		{
			return;
		}
		signedOff.put(CampaignPanel.small("First version, as signed off then"));
		if (lines.isEmpty())
		{
			signedOff.put(CampaignPanel.smallText("No lines: the first version had no route then either."));
		}
		for (SignedOff.Line line : lines)
		{
			WrappedText words = new WrappedText(FontManager.getRunescapeFont(), Color.WHITE);
			words.setText(line.getWords());
			WrappedText target = CampaignPanel.smallText(line.getTarget());
			target.setForeground(ColorScheme.LIGHT_GRAY_COLOR.darker());
			target.setVisible(!line.getTarget().isEmpty());
			Column both = new Column(0);
			both.put(words);
			both.put(target);
			signedOff.put(both);
		}
	}
}
