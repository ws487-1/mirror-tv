# Changelog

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
