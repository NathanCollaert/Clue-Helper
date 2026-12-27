package com.cluehelper;

import com.cluehelper.campaign.CampaignPlugin;
import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class ClueHelperPluginTest
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(ClueHelperPlugin.class, CampaignPlugin.class);
		RuneLite.main(args);
	}
}
