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
  <img src="docs/images/talk-to-ned.webp" alt="The Clue Helper box under Clue Scroll's says &quot;Talk to Ned&quot;; a path line leads through the outlined door to Ned in Draynor Village">
</p>


## Getting started

1. Install **Clue Helper** from the Plugin Hub and keep RuneLite's **Clue Scroll** plugin turned on.
2. Read a clue.
3. Open your bank once, so banked teleports and items count too.

A small **Clue Helper** box appears under Clue Scroll's: what to do now, the items it needs, and the step after it.

<p>
  <img src="docs/images/max-cape.webp" alt="The Clue Helper box says &quot;Max cape: Tele to POH&quot; and the worn Max cape is outlined in the equipment panel">
</p>


## What it does

| | |
|---|---|
| 🧭 **Routes** | The fastest way there from every teleport you carry, wear, bank or have in your house. |
| 🏦 **Bank stops** | A bank trip only when it's faster, with a tab of just the items to withdraw. |
| 📖 **Spellbook** | Switches spellbook on the way when that's faster and you have the runes. |
| 🖱️ **Guidance** | Every click highlighted, with a path line to where to go next, in the scene and on the minimap. |
| 📜 **Every type** | Emotes, STASH units, Charlie, Falo, Sherlock, keys and the ways in, all guided. |
| 🔥 **Hot/cold** | Where to feel the strange device next, then the route to the dig. |
| 🧩 **Three-steps** | Keeps your quickest master three-step aside and guides combining its pieces onto slower ones. |

<p>
  <img src="docs/images/fairy-ring.webp" alt="A fairy ring clue: the box says &quot;Fairy ring: River Salve - BIP&quot; and a path line leads to the outlined fairy ring in the player's house">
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


## Settings

| Setting                               | What it does                                                                                                                                              | Default      |
|---------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------|--------------|
| Avoid Wilderness                      | Never: no limit. Avoid: Wilderness routes only for clues in the Wilderness. Always: a red warning instead of a route into it                              | Never        |
| Bank the scroll book                  | Bank the master scroll book before a teleport into the Wilderness                                                                                         | On           |
| Use the bank                          | Count banked teleports and items, and GIM group storage                                                                                                   | On           |
| Save consumables                      | Weigh what a teleport uses up against its speed                                                                                                           | Flat fee     |
| Spellbook changes                     | Which spellbook changes routes may use: none, Spellbook Swap only, or all                                                                                 | All          |
| Three-step swaps                      | Keep your quickest master three-step and guide combining its pieces onto slower ones                                                                      | On           |
| Three-step to keep                    | Score three-steps by the teleports you have now, or as a maxed account would                                                                              | Quickest now |
| Highlight items / spells / menu lines | What gets highlighted for the current action                                                                                                              | On           |
| Withdraw tab                          | Open a bank tab with only the items to withdraw (uses Bank Tags)                                                                                          | On           |
| Path                                  | Draw the path line to where to go next, in the scene and on the minimap                                                                                   | On           |
| Overlay                               | None, Separate (its own overlay under Clue Scroll's), Combined (one overlay with Clue Scroll's text on top) or Helper only (Clue Scroll's overlay hidden) | Combined     |
| Show the next step                    | Show the action after the current one in the box                                                                                                          | On           |

## Good to know

- Clue Helper stays off on seasonal, Deadman, beta and other special worlds.
- On free-to-play worlds, a path can still lead through members-only areas and shortcuts.
- Routes don't use your own Sailing boat yet; Sailing-only spots show a note to sail there.


## Privacy

Clue Helper makes no network calls. What it remembers (your bank, house, STASH units, grown spirit trees, unlocks such as Xeric's Honour and similar)
is saved in your RuneLite profile like any other plugin setting. It reads, without changing anything, the Clue Scroll
plugin's current clue, Time Tracking's farming patches and the names Easy Teleports
gives teleport places. A route report only leaves
your computer when you paste it somewhere yourself.


## How it works

The teleport catalog, the walk table and the step data are bundled in the plugin, generated from the game cache and
Shortest Path's transport data. A route search ranks every way from where you stand to the step by game ticks, using
times measured in game. The data is regenerated when a game update changes clue steps or transports.


## Credits

Teleport data, the world collision map and the walking rules are derived from
[Shortest Path](https://github.com/Skretzo/shortest-path) (BSD 2-Clause); see [NOTICE](NOTICE).
