package com.cluehelper.campaign;

import com.cluehelper.campaign.Asks.Said;
import com.cluehelper.campaign.CampaignPanel.*;
import java.awt.BorderLayout;
import java.awt.Color;
import java.util.stream.Stream;
import javax.swing.*;
import net.runelite.client.ui.*;

/** The one thing to look at during a play, with its three answers. For the Swing thread. */
class AskCard extends Column
{
	private static final int NOTE_LINES = 2;

	private final Controls controls;
	private final JLabel id = CampaignPanel.small("");
	private final WrappedText clicks = new WrappedText(FontManager.getRunescapeFont(), Color.WHITE);
	private final WrappedText seen = new WrappedText(FontManager.getRunescapeFont(), Color.WHITE);
	private final WrappedText needs = CampaignPanel.smallText("");
	private final JTextArea seenInstead = CampaignPanel.noteField(NOTE_LINES);

	private Ask shown;

	AskCard(Controls controls)
	{
		super(CampaignPanel.GAP);
		this.controls = controls;
		CampaignPanel.asACard(this);
		JLabel heading = CampaignPanel.small("Look for");
		heading.setForeground(ColorScheme.BRAND_ORANGE);
		JButton asDescribed = button(Said.AS_DESCRIBED);
		asDescribed.setForeground(ColorScheme.BRAND_ORANGE);
		JButton notSo = button(Said.NOT_SO);
		notSo.setEnabled(false);
		seenInstead.getDocument().addDocumentListener(CampaignPanel.onChange(() -> notSo.setEnabled(!seenInstead.getText().isBlank())));
		Stream.of(besideEachOther(heading, id, BorderLayout.EAST), needs, clicks, CampaignPanel.small("You should see"), seen, asDescribed,
				CampaignPanel.small("Or what you saw instead"), seenInstead, besideEachOther(notSo, button(Said.DID_NOT_COME_UP), BorderLayout.CENTER))
			.forEach(this::put);
	}

	private JButton button(Said said)
	{
		JButton button = new JButton(said.words);
		button.addActionListener(event ->
		{
			String note = seenInstead.getText().trim();
			seenInstead.setText("");
			controls.answer(shown.getId(), said, said == Said.NOT_SO ? note : null);
		});
		return button;
	}

	private static JPanel besideEachOther(JComponent left, JComponent right, String place)
	{
		JPanel row = new JPanel(new BorderLayout(CampaignPanel.GAP, 0));
		row.setOpaque(false);
		row.add(left, BorderLayout.WEST);
		row.add(right, place);
		return row;
	}

	/** @param ask null for none */
	void show(Ask ask)
	{
		setVisible(ask != null);
		if (ask == null || ask.equals(shown))
		{
			return;
		}
		shown = ask;
		id.setText(ask.getId());
		needs.setText("First: " + ask.getNeeds());
		needs.setVisible(ask.getNeeds() != null);
		clicks.setText(ask.getClicks());
		seen.setText(ask.getSeen());
		seenInstead.setText("");
	}
}
