# Changelog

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
