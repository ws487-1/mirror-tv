# Changelog

## v5 (round 5: Home layout, Explore and Sources polish, performance)
- Greeting: the words fade, the blurred backdrop holds for a beat, then Home (loaded underneath during the greeting) fades in gently.
- Home: no row title; the art is 72px from the left and top and reaches down to one poster gap above the row; clock 20% bigger with its top level with the art; clock, date and menu sit 72px from the right edge; menu words a little larger; no dark fade over the posters; the row is an endless carousel; Up from the row goes to Settings; Down from the menu lands on the featured title.
- Search: opens on the search box; Back leaves (it no longer deletes); keyboard and results moved down to sit in the middle.
- Explore: every genre can be reached; the menu art has no logo or caption and is centred top to bottom at the same height and right edge as on the grid; All / Movies / Series move from the menu's corner to above the posters, and can be switched on the grid (Up from the top row).
- Sources: rows arrive in a quick cascade; the whole list scrolls; spinner with "Loading N addons"; filter by addon (All, or one addon) and Refresh above the list (Up from the first row).
- Settings: unfocused rows a little brighter (there was no overlay).
- Performance: focus that rests 150 ms on a title preloads its Details data, backdrop, logo and first cast photos (cancelled when focus moves on); poster slots are keyed so scrolling reuses them instead of recomposing every poster; TMDB JSON and Details caches are bounded; images and JSON are released when Android reports low memory.

## v4 (round 4: Episodes transition, addons, new Explore)
- Episodes: the list starts at the top; once you scroll, the focused still rests just under the logo and season count. OK slides the still across under the logo and Sources fades in with the logo kept. Back slides it home. Left/Right switches season with a slide and lands on the same episode number (or the closest).
- Addons: Settings > Addons serves a small page on your Wi-Fi (address and QR code on screen) where you paste Stremio addon manifest URLs; they are stored on the box only. Sources lists the streams your addons return (IMDb id, or imdb:season:episode), and the player plays direct links with ExoPlayer. Torrent-only streams are shown but can't be played.
- Details page: the page names are replaced by flat up/down pointers at the top and bottom centre.
- Person page: bigger portrait, posters pushed lower, up to 7 lines of biography, outline no longer clipped.
- Explore: new menu with All / Movies / Series along the top and sections and genres down the left; the focused section's first title shows as large artwork. OK fades into a 4 x 2 poster grid where the artwork moves into place beside the grid (lined up with it), with year, runtime, age rating and IMDb score above the overview. Right past the last column turns the page.
- Age ratings are US ratings.

## v3 (round 3: images, memory, Search)
- Posters, stills and cast photos now load the smallest TMDB size that is sharp at the size drawn (w154/w185 on a 1080p box, w342 on a 4K one) instead of "original"; backdrops stay original. Posters about 12 ahead of the focus are fetched before they scroll into view.
- Memory: backdrops and logos no longer sit in two caches at once (the cause of posters vanishing), fewer backdrops kept, logos at w500 like the web app. Disk cache capped at 80 MB (was 400 MB).
- Details page: Cast & details is never skipped. Missing cast or details show a short "not available" line. Cast names and roles are centred and wrap to two lines (this also fixes names that were not shown at all, like Rebecca Ferguson). The page names at the bottom moved down and left so they clear the More like this artwork.
- Explore: posters are the same size as Home's and their outline is no longer clipped.
- Search: Up from the keyboard focuses the search box; OK opens the TV's own keyboard (and voice). Caret sits before the placeholder. The background no longer changes while typing. Results are pages of 4 x 2 larger posters with no text; Right past the last column turns the page.

## v2 (round 2: the rest of the app)
- Home: no poster dimming, item counter removed, posters 10% further apart, outline only while focus is in the row, Down from Settings lands on the first poster, Up from the row no longer jerks it back, featured rotation cycles through every Home title.
- Rails: quick ease in and out with no bounce; the edge fade only shows while a rail is moving.
- Details page: staggered fly-in, and a fly-out on Back before the image shrinks into the card. IMDb rating chip (OMDb). Cast & details and More like this pages.
- New screens: Explore (Movies and Series rows), Search (keyboard, results, recent searches), Library (Your list), Person (from a cast photo, with the photo travelling to the portrait), Episodes (vertical list with seasons), Sources (placeholder) and a mock player.
- Greeting on launch ("Good evening, Will."), any key skips it.
- Navigation sounds back (Settings > Sounds / Volume).
- App icon and banner: just the word "Mirror", bolder, with no background.

## v1 (Milestone 1)
- Native Kotlin + Jetpack Compose app, package im.wills.mirror, Google TV launcher banner, signed release.
- TMDB data layer (port of api.js: trending, logos, details, certification) and image loading with bounded caches.
- Home: blurred backdrop, artwork card with late logo, clock and date, menu, trending row with the Home dim and focus rules, featured rotation every 14s, Left/Right from the menu into the featured poster.
- OK on a Home poster expands the card into Details (Overview); Back plays the exact reverse with the shade blend and logo fades.
- Settings (requested early): Sounds, Volume, Outline highlight, Your name, Clear Library, Check for updates with the version number (v1, v2, ...), Credits.
- Self update on launch and from Settings, from updates/version.json in this repo.

### Not matched yet / open
- Explore, Search, Library, Episodes, Play (sources/player), Details deeper pages, greeting and sound arrive in milestone 2.
- Left out pending Will's call: the "n / total" counter on the Home row, the "TMDB 7.8" chip on Details.
