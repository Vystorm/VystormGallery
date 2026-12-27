## 1.28.0 — 2026-12-27

- New languages: Dutch, Polish, Indonesian, Japanese, Korean, Turkish, Vietnamese and Greek. All texts are translated, 16 languages in total. Players get the language of their Minecraft client automatically or pick one with `/language`. Vystorm Core 0.92.0 has the same languages for its own menus and the language selection.

## 1.27.0 — 2026-12-26

- Needs Vystorm Core 0.91.0 or newer.
- Before locking a painting, changing its motif, starting a slideshow or placing a canvas by command or menu, Gallery now asks the protection plugins through Vystorm Core's protection probe instead of its own test click. What is checked and what happens on a denial stay the same; loggers such as CoreProtect still never record the test click. Plugins that skipped Gallery's own test event (`at.esoren.vystormgallery.ProtectionProbe`) now skip Core's `ProtectionProbe` marker instead.
- An artwork in an item frame also answers other plugins' protection probes: only the artist and staff may use it, as with a real click.
- YAML error handling for config.yml now comes from Vystorm Core. A broken file is still left unchanged and named with its line and column; the last working settings stay in use.

## 1.26.2 — 2026-12-26

- Stopping or reloading the plugin now closes every gallery menu a player has open (motifs, playlists, painting menus, exhibitions), so no icon can be taken out of a menu that no longer answers clicks.
- `/vgallery artworks review` from the console shows its page line in the server's language.

## 1.26.1 — 2026-12-22

- config.yml: every setting now has a short explanation in plain English, which the config editor (/vadmin config) shows as well. No setting, default or behaviour changed, and an existing config.yml is kept as it is.

## 1.26.0 — 2026-12-20

- Tidier menus.
- `/gallery` hub: the last button now says "All menus" instead of the bare command "/vmenu".
- Motif menu (`/gallery menu`): the hint line under the title is gone. The last tab is now called "More" instead of repeating its own "Gallery" button. "Filter by name" comes first there, and both buttons have icons.
- Exhibitions (`/gallery exhibitions`): the line under the title is gone. The filter and "End tour" buttons have icons. Inside an exhibition, "Start the guided tour" now comes before "Back to exhibitions". A painting's state is a short "Loaded" or "Not loaded" (before, a long sentence) and shows once, in the list. "Edit caption" has an icon.
- My artworks (`/gallery artworks`): the "your game cannot show the paint screen" line no longer shows under every artwork. The page hint already says how to paint on the easel.
- Artwork review (staff): "Waiting for approval" only shows when approval is on (before, it was a greyed-out button). "Reports" and "Waiting for approval" have icons.
- Requires Vystorm Core 0.88.0 or newer, as before.

## 1.25.1 — 2026-12-17

- Inside: the code is split into smaller parts by feature, the way Vystorm Core is. Commands, permissions, configs and saved data stay exactly the same.
- Requires Vystorm Core 0.88.0 or newer.

## 1.25.0 — 2026-12-16

- Slideshows never cause a lag spike: at most `slideshow.max-changes-per-second` paintings (20 by default, 0 = no limit) change per second on the whole server; the others follow in the next second, longest waiting first.
- Runs on Folia: menus, scrolling, slideshows, guided tours, exhibitions and painting work there; every painting and every player is handled by the thread of its part of the world. On Folia slideshow paintings are picked up when their chunk loads (no scan of all worlds at start).
- Requires Vystorm Core 0.88.0 or newer. Update Core before you update this plugin.

## 1.24.6 — 2026-12-12

- Minecraft 1.20.6 only: changing paintings works again. Scrolling through the motifs, `/vgallery random`, `/vgallery undo`, the painting brush, slideshows and the choice in the motif menu stopped with an error.

## 1.24.5 — 2026-12-12

- `/vgallery exhibitions create` with a space in the name now says the name is not allowed and shows the name rule (letters, numbers, _ or -), instead of "Exhibition not found". The chest menu shows the same rule after a refused name.
- Russian and Chinese: the exhibition name hint no longer claims only Latin letters are allowed; names in any alphabet work.

## 1.24.4

- Requires Vystorm Core again (the no-Core Lite mode was removed).

## 1.24.3 — 2026-12-06

- Place an empty map in an empty item frame to start a blank artwork of your own. The frame shows the canvas immediately, and a chat hint explains how to get a paintbrush. Admins can turn this off with the “Empty maps as canvases” switch.
- Looking away ends scroll selection and keeps the last motif. The next wheel movement selects a hotbar slot again.
- Use `/gallery change [motif]` or `/vgallery change [motif]` while facing a painting. Complete a fitting name or click a preview in the screen picker. Players without the screen pack get a chest picker. Changes respect protection and support undo.

## 1.24.2 — 2026-12-04

- Paint Tools names its target before clearing. The colour picker waits for release, and artists keep their brush settings and per-artwork undo history when reconnecting.
- Unreadable pictures are protected from editing. Failed saves are retried. Staff can restore an archived artwork, inspect the reported picture, browse approval and report queues, and page through individual reports.
- Public maps keep their approved picture while the artist edits and submits a revision. The setup wizard offers immediate display, staff approval or disabling custom maps.
- Exhibitions accept framed Gallery art and Unicode names. Captions belong to individual shows. Owners can reorder stops, moderators can unpublish a show, and repaired indexes can be reloaded.
- Tours support quiet guidance, visitor-controlled stops, skipping unavailable stops and resuming within 24 hours. A tour that skips a stop pays no completion reward.
- The album counts currently collectible motifs, lists missing titles, and records placements even when scroll selection is off. Collection and rewards have separate setup choices.
- Players can cancel motif selection, toggle automatic selection, transfer a painting, and add named motifs directly to a playlist. Paused slideshows remember their interval. Playlist listings are paginated.
- The tutorial menu responds to reload. Brush motif copies preserve unrelated lore, and canvas copy restrictions explain blocked recipes.

## 1.24.1 — 2026-12-03

- Open `/vgallery` away from a painting to visit your album, exhibitions or artworks, return to the main menu, or report a framed artwork. Both motif pickers link to the Gallery.
- Search motifs and exhibitions by name. Visitors can open and tour public shows by command, and choose the owner when names match. Owners can edit a stop’s caption from the exhibition. Visitors can end a tour from the browser.
- Removing an exhibition painting, clearing a playlist and deleting an artwork now ask for confirmation. Console artwork deletion requires the full ID followed by `confirm`.
- Tab completion offers eligible motifs, accessible exhibitions and staff moderation targets. Paint Tools has a Back button, and exhibitions explain missing painting targets and empty shows.

## 1.24.0 — 2026-12-03

- Gallery now starts even when Vystorm Core is missing or older than 0.66.0. Players can still right-click a painting with an empty hand and scroll through motifs that fit, or sneak-click to change it once. Install Core 0.66.0 or newer for menus, commands, custom artwork and settings.

## 1.23.0 — 2026-11-29

- With Vystorm Core 0.74.0 or newer and Vystorm Protect, the Plugins section of each area's menu lets you control motif changes, painting locks, slideshow playback, canvas painting and guided tour starts. Without these integrations, Gallery works as before.

## 1.22.0 — 2026-11-27

- Painting in game: players paint their own pictures on maps. My artworks (`/vgallery artworks`, also in the Vystorm Core main menu) gives a blank canvas map and a paintbrush. Hang the canvas in an item frame (wall, floor or ceiling, any rotation, glow frames too), hold the brush, look at it and hold the right mouse button: the stroke follows where you look. A left click paints one dot, sneak + left click undoes.
- Tools: pencil 1 px, brush 3 px and 7 px, eraser, fill, line, rectangle and pick colour, plus mirror mode, undo and redo (50 steps) and clear (asks first). Sneak + right click opens the tools and all 244 colours a map can show, grouped by hue, with your recent colours; sneak + mouse wheel steps through the tools. On Vystorm Screens the colours are exactly coloured swatches; in the chest menu they are dyed leather with the colour code in the name.
- Only the artist paints on an artwork; everybody else sees it. A painting artist's clicks never turn the frame or take the map out. New switch `painting.protect-frames` (on): only the artist and staff take an artwork out of its frame, turn it or break the frame; explosions and mobs leave it hanging, and when the wall goes the frame drops without the map (the artist gets another map in My artworks). Artists cannot delete an artwork that staff locked or hid or that has reports.
- Copies: every map of an artwork shows the same picture, and the artist gets more maps from My artworks. Others may copy an artwork map in a crafting table, crafter or cartography table only when its artist allows copies (off by default). Locking or zooming an artwork map is refused, because it would make a map without the picture.
- A paint screen (canvas and colours side by side, click or hold right to paint) for players whose game can show maps inside Vystorm Screens: Paper or Purpur with Core's screen pack, clients below 26.3. Everyone else gets one line pointing to the easel. Switch `painting.screen-editor.enabled` (on).
- Moderation: `/vgallery report [reason]` while looking at an artwork (switch `painting.reports.enabled`, on). Staff with `vystormgallery.paint.moderate` (op) get a review list with reported artworks first (`/vgallery artworks review` or My artworks): preview, hide (others see a striped canvas), lock, approve, dismiss reports, delete and ban a player from painting with a reason. Every staff action also works from the console (`/vgallery artworks hide ID` and so on) and writes one line to the console log. `painting.require-approval` (off by default): new and changed artworks show only to their artist and staff until approved.
- Limits: `painting.max-per-player` (5) and `painting.max-total` (2000); `vystormgallery.paint.unlimited` (op) has no per-player limit. New permission `vystormgallery.paint` (everyone).
- Storage: `artworks.yml` and one indexed PNG per artwork in `artworks/` (the map colours exactly, about 1 KB for a blank canvas and at most about 18 KB). Strokes are saved when painting stops, at the latest every `painting.autosave-seconds` (30), when the painter leaves and when the server stops. Files are written atomically; a damaged file is kept aside and not overwritten. Deleted artworks keep their picture in `artworks/deleted/`.
- Nothing runs while nobody paints: only players who just painted are checked each tick.
- Painting motifs, playlists, slideshows and exhibitions are unchanged. The new keys are added to your existing `config.yml` with their comments. The plugin still needs Vystorm Core 0.66.0 or newer. All texts come in all seven languages.

## 1.21.0 — not released on its own, part of 1.22.0

- The motif menu now does what `/vgallery playlist`, `/vgallery random` and `/vgallery undo` did, so players no longer have to type them. A new Playlist tab shows the painting's saved slideshow order. Each entry has Move first, Move last and Remove, and below the list are "Add this motif" (adds the painting's current motif) and "Clear list", which asks before it clears. Random and Undo are buttons at the bottom of the menu; both close the menu so you see the new motif on the wall.
- In the chest menu (players without Vystorm Screens) the same parts are there. The new book button opens a playlist chest: left-click an entry to move it first, right-click to move it last, shift-click to remove it. That chest also has Back, Add this motif and Clear list (click once more to confirm). The motif chest also gets Random and Undo buttons.
- Every button runs the same code as its command, with the same checks: permission `vystormgallery.slideshow` for playlists, the switches `slideshow.enabled`, `slideshow.playlists.enabled` and `undo.enabled`, painting locks and protection plugins. If a switch is off, its part does not show up in the menu.
- The commands are unchanged and still work. There are no new config keys or permissions, and the plugin still needs Vystorm Core 0.66.0 or newer. All texts come in all seven languages.
- In a paged chest menu with five buttons, the buttons now sit side by side between the page arrows.

## 1.20.0 — 2026-11-22

- Two new rankings from the painting exhibitions: `gallery:votes`, the players whose published exhibitions received the most votes, and `gallery:paintings`, the players who show the most paintings in their published exhibitions. Vystorm Boards shows them on a board with `{type: top, source: "gallery:votes", rows: 10}`, and the same values are placeholders, for example `%vystorm_gallery_top_votes_1_name%` and `%vystorm_gallery_rank_paintings%`. They are counted from what `exhibitions.yml` already holds, so players who are offline are listed from the first start. Hidden exhibitions never count, and no title or position is shown.
- The rankings need Vystorm Core 0.67.0 or newer, and Vystorm Boards 1.21.0 or newer to show them on a board. The plugin itself still runs with Vystorm Core 0.66.0 or newer; with an older Core it offers no rankings and everything else works as before.
- New switch `rankings.enabled`, on by default and listed in `/vadmin features` as "Rankings" in seven languages. Off, or with `exhibitions.enabled` or `gallery.enabled` off, the rankings are not offered; the change applies at once without a restart.
- The file format of `exhibitions.yml` is unchanged.

## 1.19.1 — 2026-11-20

- New values `exhibitions.max-per-owner` (default 10) and `exhibitions.max-paintings` (default 60), each 1 to 1000: a building team can now put more than 60 paintings into one exhibition once the server raises the value. The defaults are the old fixed limits, and the keys are added to your existing `config.yml` with their comments.
- The limit message names the numbers the server uses, in all seven languages.
- A lower value only stops new exhibitions and paintings; bigger exhibitions stay as they are and can still be edited.
- Going back to 1.19.0 with raised limits: as long as an owner has more than 10 exhibitions or an exhibition more than 60 paintings, 1.19.0 shows no exhibitions and leaves `exhibitions.yml` unchanged; with this version again everything is back.

## 1.19.0 — 2026-11-20

- `/vgallery reload` with a YAML syntax error in `config.yml` keeps the last working settings instead of falling back to the defaults, and answers with the line and column of the error (also shown in the console, as on start). The file is never changed.
- `/vadmin features` shows every switch of the plugin with a readable name in the admin's language, for example "Lock break protection" instead of "Lock › Protect break".
- `/vgallery playlist` with `slideshow.enabled` off now stays in help and tab completion and answers "This needs “Slideshows” (slideshow.enabled), which is switched off on this server." Before, it disappeared and typing it gave "unknown subcommand", so it was not clear which switch to turn on.
- The Settings tab of the motif menu is a list on Vystorm Screens: "Lock this painting", "Slideshow on this painting", "Interval (seconds)" and "Next interval" each stand on one row with the current value on the right and a one-line description below, in all seven languages. Before, they were small tiles. Players without screens see the menu as before.
- The slideshow switch in the motif menu needs Vystorm Core 0.66.1 while protection checks are on (`protection-check.enabled`); with 0.66.0 use the command `/vgallery slideshow <seconds>` while looking at the painting.
- README: names the platforms the plugin was tested on (Paper and Purpur 26.2, Paper 1.20.6, Spigot 26.2).
- Requires Vystorm Core 0.66.0 or newer. Update Core before you update this plugin.

## 1.18.0 — 2026-11-18

- Requires Vystorm Core 0.65.0 or newer. Update Core before you update this plugin.
- Every feature can now be switched on and off in `config.yml`. All switches are on by default, so a server that updates keeps working as before; the new keys are added to your existing `config.yml` with their comments. Each switch is listed in Core's `/vadmin features` with a one-line description in seven languages and applies at once, without a restart (only `tutorial.enabled` needs one).
  - The whole plugin: `gallery.enabled`. Off: paintings behave as in vanilla (no scroll mode, brush, lock protection, slideshows or tours) and every `/vgallery` command except `reload` is switched off.
  - Changing motifs: `scroll-mode.enabled`, `resize.enabled` (off: only motifs with the painting's size), `excluded-motifs.enabled` (off: the excluded list is ignored), `action-bar.enabled`, `motif-menu.enabled` (the menu, `/vgallery random` and `/vgallery MOTIF`), `undo.enabled`.
  - Slideshows: `slideshow.playlists.enabled` (off: slideshows use the normal order; playlists stay on the paintings).
  - Exhibitions: `exhibitions.enabled` (the command, the menus and the Core main menu entry; tours need it).
  - Protection: `protection-check.enabled`. Off: region and protection plugins are not asked before a motif changes; turn it off only on servers without such plugins.
  - Tutorial: `tutorial.enabled` (needs a restart).
  - Keys that already existed keep their names and are now listed as switches too: `sneak-click-flips`, `sound`, `select-on-place`, `brush`, `favourites`, `lock.protect-break`, `lock.protect-explosions`.
- A switched-off feature answers one shared message, "This feature is switched off on this server.", its subcommands are hidden from help and tab completion, and its buttons leave the menus. Locks, slideshows, playlists, albums, favourites and exhibitions stay saved and work again when the switch is back on.
- Tab completion and help follow a switch at once, without registering the command again.
- Placeholders: the plugin registers its values with Vystorm Core under the namespace `gallery`: motifs found and all motifs, completed and rewarded size groups, the player's exhibitions and their votes, published exhibitions, and whether the player is on a tour. Examples: `%vystorm_gallery_album_found%` (motifs the player discovered) and `{gallery:exhibitions_published}`. `/vadmin placeholders gallery` lists them. A value of a switched-off feature is empty.
- The off messages of the album and of tours are now the shared message.

## 1.17.0 — 2026-11-17

- Requires Vystorm Core 0.64.0 or newer. Update Core before you update this plugin.
- The order in which Vystorm plugins react to the same event is now set in one place, Vystorm Core (`event-order` in Core's `config.yml`). The painting lock (breaking and explosions) now denies before other plugins act.
- A damaged `tours.yml` is now set aside instead of being overwritten by the next save.
- License: GPL-3.0 from this version. Earlier versions stay under the MIT License.

## 1.16.1 — 2026-11-16

- Tab completion for `/vgallery exhibitions`: the first word now suggests the available actions (create, open, add, title, description, publish, hide, delete, tour, caption, stop-tour).

## 1.16.0 — 2026-11-15

- Rebuild the motif picker, exhibition browser and exhibition owner tools as Core Panels with selection, paging, tabs and localized controls.
- Keep all three chest views as fallbacks for unavailable Panels or older Core. No item-moving menus were found; existing album and playlist dialogs remain unchanged.

## 1.15.0 — 2026-11-12

- Guided tours: a published exhibition with two or more paintings gets a **Tour** button. Visitors walk to each painting in order (the action bar shows the way) and read the caption of each stop; owners set captions by looking at a painting and using `/vgallery exhibitions caption NAME TEXT`. Finishing a tour gives a reward once per exhibition (owners get none for their own). `/vgallery exhibitions stop-tour` ends a tour. Settings under `tours`, also in the first-run setup.

## 1.14.0 — 2026-11-11

- Motif album: every motif you hang is collected. `/vgallery album` shows your progress per painting size (1×1, 2×1, 4×4, …); completing a whole size earns a one-time reward (50 XP by default, optional console commands under `album.reward-commands`).

## 1.13.0 — 2026-11-11

- Short tutorial in the main menu (/vmenu → Tutorials) in all seven languages.
- /gallery works as a short name for /vgallery.

## 1.12.0 — 2026-11-10

- First-run setup: when the plugin is installed for the first time, admins answer a few questions or take the recommended settings, with a preview before anything is saved (needs Vystorm Core 0.54.0 or newer).
- All settings, including extra configuration files, appear in Core's new `/vadmin config` menu.

## 1.11.1 (2026-11-08)

- Every motif change, scroll session, brush copy and unlock rechecks permission, game mode, lock and region protection at the moment of the change; protection probes are never fired for ineligible players.
- Scroll sessions end when the player walks away, times out or loses the permission instead of changing the painting.
- Menu clicks act one tick after the click and only while the menu is still open (no inventory changes inside the click event).
- Damaged exhibition files (wrong text types, fractional or out-of-range coordinates, invalid motifs) are kept unchanged instead of being coerced and overwritten; re-adding a painting keeps its place and the votes.
- Non-finite distances fall back to the defaults, oversized durations are rejected, and a lower max-seconds applies to running slideshows after a reload.

## 1.11.0 - Painting exhibitions

Use `/vgallery exhibitions` or the Core menu to create named exhibitions, add paintings you are looking at, edit the title and description, and explicitly publish a private draft. Existing painting locks and region protection checks still apply when adding a painting. This feature catalogs paintings and coordinates; it does not move paintings or grant access to protected areas.

Visitors can browse published exhibitions and toggle their single vote. Owners cannot vote for their own exhibition. Changing the paintings resets its votes; removing its last painting makes it private. Hiding an exhibition immediately blocks votes from already-open menus. Unloaded or removed paintings show their saved information without loading chunks.

Metadata and votes persist atomically in `exhibitions.yml`. Limits: 10 exhibitions per player, 60 paintings each, 64 characters for titles and 240 for descriptions. Invalid files are retained with editing disabled. All new messages are available in all seven bundled languages.

## 1.10.0 - Spigot and CraftBukkit compatibility

- Require Vystorm Core 0.51.0 or newer.
- Use shared Bukkit registry keys and Core messaging/entity lookups; keep the optional modern Paper painting adapter isolated.
- Validation: 65 automated checks (0 skipped), plus combined startup, listener registration and Core diagnostics/help on official Spigot26.3 and CraftBukkit26.3.
- Platform detail: On Spigot, painting menu icons use ordinary painting items; native modern painting-item previews remain a guarded Paper capability.

## 1.9.0 (2026-11-06)

- Add complete French (`fr`), Brazilian Portuguese (`pt_br`), Italian (`it`) and Russian (`ru`) language bundles. Minecraft client locales and the Core language selector choose them automatically.
- Validate packaged language keys, placeholders, formatting and tutorial coverage in server-loader tests.

## 1.8.0 (2026-11-05)

- Move the current motif to either end of a slideshow playlist with `/vgallery playlist first` and `last`, without rebuilding the list or changing the painting. Existing permissions, locks and region checks apply. Includes English, German and Simplified Chinese commands and feedback.

# Changelog

## 1.7.0 (2026-11-03)

- Runs on Paper 1.20.6 – 26.x. Java 21 bytecode and minimum API 1.20.6; requires Vystorm Core 0.48.0+ for feature detection and inventory compatibility.
- Isolated modern painting registry, titles and item previews in a bundled adapter, selected by available API features. On 1.20.6 menus use ordinary painting icons and readable motif names; only server-supported motifs are available. No Gallery editing or slideshow feature is disabled.
- Added offline `compat1206` compilation and a real 1.20.6 API linkage/fallback smoke check to `check`, plus adapter selection tests.

## 1.6.0 (2026-11-03)

- **Slideshow playlists**: `/vgallery playlist [add|remove|clear|list]` manages up to 54 distinct motifs per painting. Add or remove the currently displayed motif; playback follows the saved insertion order or the existing shuffle setting. Lists persist on the painting across restarts and chunk reloads. Clearing the list restores the normal slideshow selection.
- Missing, excluded, wrong-sized or non-fitting motifs are skipped without substituting unrelated motifs. Playlist access respects painting locks, region protection, spectator mode and the existing use/slideshow permissions. Uses existing slideshow settings; no new config keys.
- Localized commands, help and messages in English, German and Simplified Chinese, with tests for persistence, limits, access checks, candidate selection and command routing.

## 1.5.0 (2026-11-02)

- **Undo motif changes**: `/vgallery undo` restores the motif before your last successful manual change on the painting you look at. One step per online player, cleared by later Gallery changes to that painting (including slideshow steps). Locks, protection plugins, configured motifs and wall space are checked again. Uses `vystormgallery.use`; no new config keys.
- Localized command, help and messages in English, German (`rückgängig`) and Simplified Chinese (`撤销`).

## 1.4.0 (unreleased)

- **Favourite motifs**: shift-click a motif in the motif menu to mark it as a favourite. Favourites are shown first, with a star, in every motif menu you open, so the motifs you use for your builds are always on the first page; shift-click again removes the mark. Stored on the player (up to 54). Config `favourites` (default `true`).

## 1.3.0 (unreleased)

Needs Vystorm Core 0.45.0.

- Simplified Chinese (zh_cn) translation.
- `/vgallery` now runs through Vystorm Core's command system: subcommands, help, tab completion and error messages in the player's language (`/vgallery zufall`, `/vgallery 随机`, `/vgallery diashow aus` work next to the English names for everyone), a clickable `/vgallery help` (`hilfe`, `帮助`), a "did you mean" for typos and an entry in `/vhelp`. A word that is no subcommand still hangs the motif of that name. New localized root commands `/gemaelde`, `/gemälde` (German) and `/画廊` (Chinese) from the language files (`commands.vgallery.*`); which languages are active is set server-wide in Core (`commands.localized-aliases`). `/vgallery` and every English subcommand stay. The command is no longer declared in plugin.yml.

## 1.2.0 (2026-10-30)

- **Painting lock**: the padlock in the motif menu or `/vgallery lock` locks a painting to its owner. Others cannot change its motif (scrolling, sneak-click, brush, menu, `/vgallery random`, `/vgallery <motif>`) and see who locked it; others and their projectiles cannot break it (`lock.protect-break`) and explosions leave it hanging (`lock.protect-explosions`). `vystormgallery.bypass` (op) can change, break and unlock any painting. Locking asks the protection plugins first. Stored on the painting itself, no data file.
- **Slideshow paintings**: the clock in the motif menu (left-click start/stop, right-click next interval) or `/vgallery slideshow [seconds|off]` makes a painting show the next motif every few seconds (`30`, `30s`, `5m`, `1h`). Same-size motifs by default so walls never shift, optional random order, only while a player is within `slideshow.player-range` and only in loaded chunks. Keeps running after restarts (stored on the painting).
- Motif menu: lock and slideshow buttons at the end of the last row (between the arrows when the menu has pages). With the vanilla motifs everything still fits one page.
- New permissions `vystormgallery.lock` and `vystormgallery.slideshow` (default: everyone), `vystormgallery.bypass` (op). New config sections `lock` and `slideshow` (both on by default); existing configs get the defaults automatically.
- New texts in `lang/en.yml` and `lang/de.yml`; `usage` mentions `lock` and `slideshow`.

Fixed (before release):

- The test right-click Gallery fires to ask protection plugins before locking a painting or starting a slideshow was a plain click event, so other plugins (loggers such as CoreProtect, click rewards, other painting plugins) could treat it as a real click. It is now its own event type (`ProtectionProbe`, documented in the README) that is cancelled right after the protection plugins answered (end of `HIGHEST`), so `MONITOR` listeners and listeners that skip cancelled events never see it; a denial from a later listener still counts.

## 1.1.0 (2026-10-29)

- `/vgallery <motif>` hangs a motif by name on the painting you look at (e.g. `/vgallery skull_and_roses`, namespace optional for datapack motifs). Tab completion lists every motif that is not excluded; mode and `excluded` are respected.
- The motif menu gets pages when a server has more than 54 motifs (datapacks): 45 motifs per page with arrows in the bottom row. Before, motifs past the 54th were missing. The menu opens on the page with the painting's current motif, which now glints and is marked "Current motif".
- New texts in `lang/en.yml` and `lang/de.yml`: `menu-title-page`, `menu-current`, `menu-previous`, `menu-next`, `unknown-motif`; `usage` mentions the motif name.

## 1.0.1 (2026-10-28)

- Registers itself for the Vystorm Core update check (Core 0.40.2+); older Cores are unaffected.

## 1.0.0 (2026-10-28)

- First release: right-click + scroll to flip painting motifs, sneak + right-click flips one, fit/same-size mode, excluded motifs, datapack motifs, English and German messages, `/vgallery reload`.
- Built on Vystorm Core: Core language system (`lang/en.yml`, `lang/de.yml`), in-game config editor (`/vadmin config`), Core task groups and atomic file writes.
- Motif menu (`/vgallery`), `/vgallery random`, painting brush, motif choice right after hanging, size and position in the action bar, pitch by size.
