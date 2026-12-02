# Contributing

Clue Helper is maintained by one person in their spare time, so an answer can take a while. Trying something
yourself is welcome; this page says what works from a plain clone and what doesn't.

## Build, test and run

You need a JDK 17 (the code itself is compiled for Java 11, as the Plugin Hub does).

```bash
./gradlew test    # the suite
./gradlew dev     # a RuneLite client with Clue Helper loaded, in developer mode
```

The campaign tests replay recorded routes from
[Clue-Helper-Recordings](https://github.com/NathanCollaert/Clue-Helper-Recordings). Clone it beside this folder
(`../Clue-Helper-Recordings`) to run them; without it they are skipped. `recordings.pin` names the commit CI replays.

## What you can change, and what gets overwritten

- **Code** under `src/main/java` and `src/test/java`: change it freely.
- **The data the plugin loads** (everything under `src/main/resources`) is baked from the tables under
  `src/test/resources` by `./gradlew bakeData`. Run it after changing one of those tables.
- **Generated tables**: a file whose first line says "Don't edit", and the step files under
  `src/test/resources/com/cluehelper/step/steps/`, are regenerated every day from the game cache and
  [Shortest Path](https://github.com/Skretzo/shortest-path) by tools that are not in this repository. A hand edit
  there is overwritten by the next bake.

So a data problem (a wrong or missing teleport, a wrong tile, a step guided wrong) is best sent as an
[issue](https://github.com/NathanCollaert/Clue-Helper/issues/new?template=issue.yml), or as a route report from the
Clue Helper box (right-click it, **Report route**): the fix has to go into the generator to last.

## Pull requests

- Open them against `dev`, never `main`; `main` only receives `dev` at a release.
- The suite must pass.
- A change that alters a route or a guide line is replayed in game by the maintainer before it is merged, so a pull
  request like that waits for a play session.
- The Plugin Hub's rules hold for everything under `src/main/java`: no reflection, no network calls, no file access
  outside RuneLite's own, nothing that clicks or types for the player, and a size limit on the source, which this
  plugin is close to. `ConventionsTest` checks some of these.
