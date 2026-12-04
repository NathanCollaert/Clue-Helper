# Clue Helper

## Code

- Instance fields in `src/main/java` are private by default through `lombok.config`: leave out `private` on them, and
  keep it on static fields, which the setting does not cover. A field another class reads takes `@PackagePrivate`, or
  `@FieldDefaults(level = AccessLevel.PACKAGE)` on its class. Tests keep explicit modifiers (`src/test/lombok.config`).
- `ConventionsTest` fails on any call spelled like one of the Clue Scroll plugin's mutators (`.update(`, `.reset(`,
  `.signal(` and the others in its pattern) in a main file that imports core's `cluescrolls` package, whatever the
  receiver is. Read its list before naming a method such a file will call.

## Branches

- Work on `dev`. `main` only receives `dev` through a pull request at release time; a GitHub branch rule
  blocks pushing to `main` directly.
- Pull `dev` before starting work. The daily bake workflow (`.github/workflows/bake.yml`, started on `dev` each
  morning by `bake-schedule.yml`, so a change to it applies without a release) never pushes to `dev`: on days the
  generated or baked files change it force-pushes them to the `bake` branch and opens or refreshes one "Regenerate the
  bundled data" pull request into `dev`. It does so even when the tests fail (the run ends red and the pull request
  lists everything that needs looking at, the changed campaign steps included): replay them before merging it. A
  commit of yours on top of `bake` (a `recordings.pin` after the replay) stops the force-push until the pull request
  is merged or closed. Merging is always done by hand; the bake closes the pull request itself once `dev` has the same
  data. When Shortest Path's hub pin doesn't regenerate, the bake makes the data from the pin that last worked and
  opens a `shortest-path` issue with the error: the fix goes in Clue-Helper-Tools, and the next bake takes the new pin
  and closes the issue.
- The same workflow opens an issue labelled `missing-teleport` for every teleport on the wiki's Transportation page
  that the catalog has no row for, and closes it once the catalog has one. The row is added in Clue-Helper-Tools, from
  the draft in the issue. An issue closed as not planned is never raised again.

## Releasing

- Just before tagging a release, run `./gradlew bakeData` and then `./gradlew test`, and commit any
  change. The daily bake can be up to a day behind the RuneLite release the plugin is built against.
