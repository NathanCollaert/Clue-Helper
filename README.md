<h1>Clue Helper</h1>

<p>
  <b>A click-by-click guide to every clue step, routed from the teleports you own.</b>
</p>

<p>
  <a href="https://runelite.net/plugin-hub/show/clue-helper"><img src="https://img.shields.io/endpoint?url=https://api.runelite.net/pluginhub/shields/installs/plugin/clue-helper" alt="Plugin Hub installs"></a>
  <a href="https://github.com/NathanCollaert/Clue-Helper/issues/new?template=route-report.yml"><img src="https://img.shields.io/badge/report-slow%20route-orange" alt="Report a slow route"></a>
  <a href="https://github.com/NathanCollaert/Clue-Helper/issues/new?template=issue.yml"><img src="https://img.shields.io/badge/report-bug-red" alt="Report a bug"></a>
</p>

Clue Helper runs alongside RuneLite's built-in **Clue Scroll** plugin. Clue Scroll tells you *what* the step is; Clue
Helper tells you the quickest way to *get there* with what's in your inventory, your bank, your house and your
spellbook, and highlights every click on the way.

<p>
  <img src="docs/images/talk-to-ned.webp" width="820" alt="The Clue Helper box under Clue Scroll's says &quot;Talk to Ned&quot;; a path line leads through the outlined door to Ned in Draynor Village">
</p>


## Getting started

1. Install **Clue Helper** from the Plugin Hub and keep RuneLite's **Clue Scroll** plugin turned on.
2. Read a clue.
3. Open your bank once, so banked teleports and items count too.

A small **Clue Helper** box appears under Clue Scroll's: what to do now, the items it needs, and the step after it.

<p>
  <img src="docs/images/max-cape.webp" width="820" alt="The Clue Helper box says &quot;Max cape: Tele to POH&quot; and the worn Max cape is outlined in the equipment panel">
</p>


<p>
  <img src="docs/images/features.webp" width="930" alt="What it does: routes from every teleport you carry, wear, bank or have in your house; bank stops only when faster, with a withdraw tab; spellbook changes on the way; every click highlighted with a path line; every clue type guided, including emotes, STASH units, Charlie, Falo, Sherlock and keys; hot/cold guidance to the dig; and keeping your quickest master three-step">
</p>

<p>
  <img src="docs/images/fairy-ring.webp" width="820" alt="A fairy ring clue: the box says &quot;Fairy ring: River Salve - BIP&quot; and a path line leads to the outlined fairy ring in the player's house">
</p>


## Report a slow route or a bug

Think you have a faster way than the one Clue Helper picked, or it guided you wrong? Reporting takes ten seconds:

1. Stay on the step (where you were when the route was shown).
2. **Right-click the Clue Helper box** and choose **Report route**.
3. A GitHub issue form opens and the report is already on your clipboard: paste it (Ctrl+V) and say which way you'd
   have taken.

The report holds the plugin's version, your settings, the routes Clue Helper showed with their times, what the guide
showed and where you stood, and a compressed copy of what the route was planned from, so the exact plan can be
replayed and fixed. That copy includes the step, your quests, diaries and house, what you carry and wear, and only
those banked items a route could use: teleports, runes, tools for shortcuts and the step's own items. Counts above
10,000 are written as 10,000, and each skill level is rounded down to the nearest level a teleport, shortcut or step
needs, so the report can't be matched to you on the hiscores. It never includes the rest of your bank, your username
or your login. Once the bug is fixed, the report may be kept, without your name, as a public test case so the bug
can't come back.

Something else wrong? [Open an issue](https://github.com/NathanCollaert/Clue-Helper/issues/new?template=issue.yml).


<p>
  <img src="docs/images/settings.webp" width="930" alt="Settings with their defaults. Routes: Avoid Wilderness (Never), Wilderness risk (400,000), Use the bank (On), Save consumables (Flat fee), Spellbook changes (All), Three-step swaps (On), Three-step to keep (Quickest now). Guidance: Highlight (On), Withdraw tab (On), Path (On), Overlay (Combined), Show the next step (On)">
</p>

## Good to know

- Clue Helper stays off on seasonal, Deadman, beta and other special worlds.
- On free-to-play worlds, a path can still lead through members-only areas and shortcuts.
- Routes don't use your own Sailing boat yet; Sailing-only spots show a note to sail there.


## How it works

The teleport catalog, the walk table and the step data are bundled in the plugin, generated from the game cache and
Shortest Path's transport data. A route search ranks every way from where you stand to the step by game ticks, using
times measured in game. The data is regenerated when a game update changes clue steps or transports.


## Credits

Teleport data, the world collision map and the walking rules are derived from
[Shortest Path](https://github.com/Skretzo/shortest-path) (BSD 2-Clause); see [NOTICE](NOTICE).
