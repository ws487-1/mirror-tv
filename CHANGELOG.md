# Changelog

## v46
- Skip intro and Skip recap are words now, like Mirror's other text buttons, over a thin line that fills for 10 seconds; then they fade out and leave the intro alone. While they show, OK skips; after that OK pauses as usual.
- With the controls showing they are there for the whole intro or recap, also while paused, just above the time left (they used to float well above the bar). They can be selected there now: Up from the progress bar.

## v45
- No internet: Mirror no longer closes when it opens without a connection (the Library page, built behind the greeting, asked for its first title's logo and nothing caught the failure). A message says so, tries again every 30 seconds for 5 minutes and as soon as the box gets a connection, then waits for Retry, which is there throughout. Once connected Mirror greets again and opens whole.
- Greeting: a thin line under the words, as wide as they are, fills as Mirror loads and fades out with them. It has its own drawing thread, so it stays smooth while pages are built. The words no longer wait for the artwork.
- Progress bars (player, trailer, Up next) move on every frame; a seek glides to its new place. The 10 second steps are unchanged.
- Next and previous episode: the controls leave, this episode stays on screen while the next one's sources are found (during the countdown when it plays by itself), then the next one's picture fades in and it starts behind that. Home no longer shows through.
- Player and trailer controls never show by themselves, only after a key press. Up next's countdown also waits while the episode list is open.

## v44
- Sides switched Home (Settings > Developer, off by default, Mirror only: Mirror Public doesn't have it). The clock and five buttons stand large on the left of Home, and they are the side menu: moving down to another page shrinks them into it, moving back up to Home enlarges them, with the page's left edge moving alongside. Left from the first poster or Back goes into them, Right or OK returns to the posters. With the rows open they leave, and the menu icons and the normal side menu take over. Coming to Home from another page always lands on its main screen.
- Screensaver: its timer also starts again from zero after a panel that only covered Mirror, and when a film or trailer ends by itself.

## v43
- Home and the original Home rebuilt for smooth movement: a press only moves finished layers, and the rows next to you are built while the remote rests.
- Explore: holding Up or Down scrolls the genre and sub-genre lists evenly and stops on a word. While you race, the page holds still, a spinner shows, and the art, background, info and posters come back together.
- Menu icons: five small icons down the left while the menu is closed (Settings > Appearance > Menu icons).
- Greeting: Home and every menu page are built behind the words, so the first visits are quick.
- Loading spinner on pages that wait for TMDB; it only appears if the wait is noticeable, then the page fades in whole.
- Quick actions (hold OK) in the title's own colours, View Details first.
- Screensaver: time spent outside Mirror no longer counts, so Mirror never opens on it.
- Trailers are off by default. Choices already made stay.
- Settings > About > Loading times measures TMDB from the box.
- Remote addon list: an edited Gist is picked up at once instead of after up to five minutes.

## v42
- Explore: the genre and sub-genre lists move as fast as the remote can go. A step only redraws the words; the rest of the page follows once you stop, whole, with the art and background keeping up from memory meanwhile. Held arrows are no longer slowed down in the lists.
- Explore gets the lists ahead of you ready in the direction you're moving, then the rest of the genre onto the box's storage. Content checks are remembered between days, and TMDB's lists stay on the box for as long as TMDB allows.
- Art on every page: up to 24 images load at once instead of 5, more small art is kept in memory, and page backgrounds are blurred once in the background instead of on every frame.
- Side menu: every section's page is built before you open the menu, so the first visit is as quick as the tenth. Back lands on the page you're looking at. Sections stay alive between visits.
- Home and the original Home: opening and closing the rows no longer rebuilds the page on every frame.
- A title's info loads the same way on More like this, Library, Search, Explore and Home: a quick fade between titles, and late details fade in.

## v41
- Remote addon list: a box can follow an online text file of addon manifest links (one per line, as many as you like), such as a secret GitHub Gist. Its address is pasted once, on the phone page in Settings > Addons. Mirror then matches the box's addons to the file each time it opens or comes back to the front, and every 6 hours while open. Settings > Addons > Check the remote list now does it on demand.
- Addons added by hand are left alone. If the file or an addon can't be read, or the file is empty, the addons that worked stay. The word "none" as the file's only line removes them all.
- The list's address and links stay on the box: never shown, logged or put in the crash report. A Gist's Raw link works too, always at its newest version.

## v40
- Side menu on every page (mockup Edge rail "Always open", with Will's changes): the time and date at the top, the five buttons centred down the left. Left opens it once there's nothing further left; on Home, Back opens it too, and Back again leaves Mirror. It slides and fades in while the page steps back to the right as a whole, so nothing is covered or cut off. A held Left stops at the first poster instead of opening it. Not in the player or full-screen trailers.
- Resting on a menu button fades its page in behind the menu. Right or OK enters it; Back puts everything back as it was. On a title's page, OK on the untouched button goes to that section's own page.
- Home: the art runs the full width, focus starts on the first poster, and the clock and menu that sat beside the art are gone. A trailer waits for your first key press, so none starts by itself when Mirror opens. "Home artwork changes every" only shows with the original Home.
- The original Home is kept (Settings > Developer > Original Home). Seven OKs on About > Credits show the Developer section.
- More like this: the art is a whole 16:9 picture on the right, with the title's logo, info, rating and story to its left, as on Library. Details grows out of that picture and shrinks back into it.
- Explore: 20 genres (Reality is new) and 564 sub-genres, up from 19 and 142. The sub-genre column scrolls. Horror, Thriller, Romance, History and Music now have series. Moving to another genre starts at its Popular list.
- Mirror Public: a second app built from the same code in every release, for friends and general testing. It installs beside Mirror, starts empty, greets without a name (Settings > Profile > Your name adds one), and updates only from its own channel (updates/public/).

## v39
- Continue watching: OK goes straight to the movie or episode. It plays the stream you last used, however long ago (Settings > Playback > Resume with the last stream now defaults to Always), otherwise it follows your source settings. The source list no longer flashes up on the way.
- Hold OK on any poster for quick actions: View Details, Episodes (series; Back returns to the poster), Add to / Remove from Library, Play Trailer, Mark as Watched / Unwatched. Works on Home, Explore, Library, Search, a person's page and More like this. Continue watching also gets Choose a Source and Remove from Continue Watching. A series is marked as a whole, up to its newest aired episode, and says "Watched" on its Details page.
- Home, rows open: Library-size posters (8 across) and landscape cards 4 across, two rows at a time (mockup "Library size"). The menu is larger and exactly as tall as the small art, with the clock to its right. Home at rest is unchanged. Details grows out of the small art and shrinks back into it, and every row's first posters are decoded before you reach the row, then the next page as you move.
- Trailers: the YouTube client Mirror tried first is now refused by YouTube, so it's gone. A second client handles trailers marked "made for kids", which the remaining one can't get. Mirror tries up to four of a title's uploads, asks again when YouTube answers with its bot check, and moves on at once when a file is refused.
- libVLC: it now starts, stops and closes away from the screen's thread, so a slow file can't freeze Mirror. Its engine is loaded once and kept, and warmed when you open the Playback panel, for a faster switch.
- Crash report: shows where Mirror was stuck when Android closed it for not responding.
- Ratings: IMDb scores come from Cinemeta (no key, no daily limit). OMDb is gone, and with it Rotten Tomatoes, Metacritic and episode ratings.
- Developer settings are gone.

## v38
- Android 7.0 and up: Mirror now installs on the same boxes as Nuvio, WuPlay and Stremio (minSdk 24, 32-bit and 64-bit ARM), still one APK. Android 12+ keeps the live blur; older boxes draw a backdrop Mirror blurs itself. Fonts, the updater (Unknown sources on Android 7), the crash report and the FFmpeg audio decoder all have their Android 7 paths. Release builds now refuse any call to newer Android without a version check, and a test walks the app on Android 7.0 and Android 15 before each release.
- Home is now "Collapsing cinema" (round 19 concept 02). The menu is much larger, every button the same size, and Settings ends level with the bottom of the art. The first row is Continue watching (Trending when there's nothing to resume). Down opens the rows: the art shrinks to the top left with the title's logo, line, progress and synopsis beside it, the clock and menu shrink into the corner, and the rows come up two at a time: Up next, Recommended, Because you watched, Trending, recently added to Library. Up from the second row opens it back out. Hold OK on Continue watching for Resume, Mark as watched, Remove, Details. The old Home extension and its Developer toggles are gone.
- Player: the times now sit above the progress bar, and the bar rests just above the buttons. The focused button's name only fades (quickly), with no other movement. The info page updates live twice a second from whichever player is running (ExoPlayer or VLC, after a switch, output change, track change or VLC hand-over), and now also shows subtitles, subtitle delay and speed.
- No picture on TMDB: people get a dark grey photo with a head-and-shoulders figure (it lines up from the round cast photo to the full portrait); posters get a "title card" with the title and year; a missing backdrop gets the same charcoal with the title.
- Settings > Playback > Resume with the last stream (default: within a week). Resuming a movie or episode plays the stream you were watching, straight away. If it no longer plays (or shows nothing in 15 s), Mirror forgets it and finds sources as usual. Hold OK to choose yourself.

## v37
- REMUX sound: Mirror now has its own FFmpeg audio decoder (an audio-only LGPL build, about 1.5 MB per CPU type). TrueHD, DTS and DTS-HD play inside ExoPlayer with the 4K picture still on the box's video chip, instead of handing the whole film to VLC.
- Audio output (Settings > Playback and the player's Audio panel) has four choices. **Automatic** (default for everyone): the original goes to the TV or receiver as it is when it says it takes it; otherwise surround is turned into Dolby Digital 5.1, which HDMI ARC and optical carry; otherwise plain sound. **Passthrough**: the original when accepted, else plain sound, never re-encoded. **Dolby Digital 5.1**: always re-encode (except tracks already Dolby Digital). **Stereo**: decoded and mixed down to two channels. Everyone starts on Automatic.
- If the TV or receiver claims a format but fails to play it, the player restarts once at the same spot sending less as a bitstream (first Dolby Digital 5.1, then plain sound), with a note saying so.
- Media3 1.12 (fixes DTS-HD "AudioTrack init failed" on low-memory boxes).
- Memory: no back buffer, and the video buffer is sized from the device (64 MB at most on 2 GB boxes).
- VLC is now only a last resort for files ExoPlayer can't open, and it never tries to decode video in software.
- Info page: Output says what's really happening (Passthrough, Re-encoded to Dolby Digital 5.1, Decoded on the box).
- Episodes button in the player (series): a list down the right side while the picture keeps playing (mockup B). Season tabs at the top (Up from the first episode, Left/Right to change season), watched ticks and progress lines, the playing episode marked. The focused episode opens up with its still and summary. OK plays it; Back or Left closes.

## v36
- New player (round 18, Will's layout): the logo and episode at the top left; the clock, "Ends at" and what's playing (2160p · HDR10 · TrueHD 7.1 · 61 Mbps) at the top right. Under the bar sit the elapsed and remaining times, then one row of lucide icons: play/pause, next episode, previous episode | subtitles, audio, streams, open in another app, info, with the Playback cog on the right. The focused icon's name shows above it. Next and previous only show for series, when those episodes exist and have aired.
- Subtitles panel: tracks (with SRT, PGS and so on), a delay stepper, four text sizes, position, and a background (shadow, box or none). Picture subtitles (PGS, VobSub) now show in ExoPlayer.
- Audio panel: tracks with codec, channels and kHz; an audio delay stepper in 50 ms steps, remembered on this box; Output can be Passthrough or Decode on the box (also in Settings > Playback).
- Streams panel: your addons' playable streams for this title. Switching keeps your place.
- Info page: source, size, player, buffer, video codec, resolution, HDR, frame rate, bitrate, audio details, network speed and dropped frames.
- Playback cog: speed (0.5x to 2x), picture (Fit, Zoom, Stretch), the player (ExoPlayer or VLC, switching keeps your place), and Up next.
- Up next: in an episode's credits (from IntroDB, or the last 30 s) the next episode's still shows with a 10 s countdown. OK plays it now, Back keeps the credits. The next episode plays its first source, from the same addon where it can.
- Skip intro / recap only shows once the video is really playing, and fades and slides in and out.
- REMUX crash: ExoPlayer is now released before VLC starts, instead of both holding memory at once. Settings > About > Crash report shows why Mirror last closed (crash, out of memory...) and what the player was doing, for a photo.
- Details: the director (films) or creators (series) lead the cast row, behind a thin divider. Series cast now comes from every season, so anthologies like Black Mirror get photos. The row holds up to 30 people (was 12).

## v35
- Explore is now genre-12 (Will's pick, round 16): Genres on the left, All / Movies / Series over the sorts and sub-genres, the focused title's logo (or name), info and story beside its art, and a 6 x 2 grid of posters sized and spaced like Library. The grid never ends: Down past the second row slides the next 6 x 2 page up, already loaded and decoded. No page counter, no "Action / Kung fu" heading. A chevron under the posters shows while there's more. The art opens into Details with the usual expand, and closes back into it.
- Lists move like a grid: Right from a genre lands on the sub-genre level with it (or the nearest), Left goes back the same way. Outlines and the chosen background change at once, without animation, so fast scrolling never loses them. Every genre's first list loads when Explore opens (its first art ready for the blurred background, which keeps the last art instead of going black), and every sub-genre of the genre you're on loads after a short pause.
- The old Explore and genre pages are gone, with their Developer toggles.
- Search: the keyboard is no longer hidden under the title info (the info moved right).
- Ratings: OMDb's free key allows 1,000 calls a day. Once used up, its "limit reached" answer was taken as "no ratings" and kept for the whole session, so IMDb vanished; TMDB vanished where the list data had no score. Now OMDb errors are never kept (and OMDb is left alone for 30 minutes), successful ratings are stored on the box for 14 days, and TMDB's score comes from the title's own details.
- Details: the Trailer button only exists when the title has a trailer that plays. It's decided before the page shows, so it never appears or disappears.
- Sample watch history, once: 6 series and 6 films part-way through, 15 finished titles (your Library is untouched).
- Settings > About > Download updates automatically (off by default): looks for a new build at launch and every 6 hours, downloads it in the background, then asks "ready to install". Without it, a pop-up offers "Download and install" (progress shown) or Later. Later waits until Mirror next opens. Never over the player.
- Home extension (For you): changing section slides the old grid out and the new one in.

## v34
- Genre pages are now standard: OK on any genre in Explore (All included) opens the two-columns page (genre-1): Genres, then sorts and sub-genres under Movies / Series / All, posters on the right. Developer settings can still switch to genre-2, 3 or 4.
- Will's rule: no row or grid ever runs off the screen. The genre grid shows three whole rows of five and moves a whole row at a time; genre-2 shows two whole rows; the genre wall two rows of tiles; the Home extension's clip fits exactly the two rows on screen, so the next row never peeks in.

## v33
- Search rebuilt as Will's pick, mockups search-1 and search-2: laid out exactly like Library. The query sits where Library's title is, with Mirror's small keyboard under it (a-m, n-z, space, delete, 123, clear). The focused result's logo or title, info and story sit beside the art. Results use Library's 8 x 2 grid and keep loading more, with the right chevron. In the results the keys give way to All / Movies / Series / People and a count. Up from the keys reaches the query, where OK opens the TV's own keyboard (voice).
- Home extension fixes (Will's photos): rows below the screen were squeezed into thin strips and left their arrows floating; the top half was blank when Continue watching is empty (the first title of the next rows shows now).
- Developer settings: one described on/off toggle per mockup; turning one on switches the others in its group off.
  - Home extension: all landscape / landscape then posters / films as posters, shows as stills / For you built like Library (round 14 home-4 and home-5).
  - Home: resume first (round 14 home-8).
  - Genre pages (OK on a genre in Explore): two columns (genre-1), two columns with art (genre-2), columns fold into Library (genre-3), art wall (genre-4). 19 genres including Anime; every sub-genre checked to have at least 40 titles.

## v32
- New Search (mockup search-7): the query and the focused result (logo or title, year and type, rating chips, story) on the left, the TV's own keyboard docked bottom left (opens by itself, voice included), results as pages of 5 x 3 posters on the right. Before you type it shows what's trending.
- Mirror's own keys (now QWERTY, styled like the TV keyboard) appear only when no TV keyboard opens, or when Settings > Appearance > Search keyboard says Mirror keys.
- Settings > Title logos has a Search option.
- Endless lists: Search results, trending, Home's row, every Explore list and genre (up to TMDB's 500-page limit, was 20), Details' More like this, and the Home extension's Top picks and Because you watched keep loading more titles as you go, until TMDB has no more. A right chevron shows while more exists. Pages that Mirror's filters empty are skipped and repeats are dropped. Library is untouched.

## v31
- Artwork keeps up with scrolling on every page (Home, Explore, Library, Search, Home extension, Details' More like this, Episodes). While you scroll fast the art swaps outright in the same frame as the focus, and the sharp full image waits until you stop; one press still gets a short soft fade.
- Every page decodes the small art of all titles in view up front (own 10 MB cache), and full-size art for neighbours only once focus rests.
- New automated check (ArtSpeedTest) that simulates a held key and reads the screen's pixels every frame.

## v30
- Home extension (round 11 mockups): press Down on Home's posters. Continue watching, Up next and new episodes, Recommended, Because you watched, Recently added, Top picks. Hold OK on a card for its menu.
- Hidden Developer settings: press OK 7 times on Settings > About > Credits. Switch the Home extension between mockups A, B and C (or off).
- Settings: the right column scrolls to the focused row, fades when you change section, drop-down rows have a chevron and animate open. The side line is gone.
- New Ratings section: IMDb, Rotten Tomatoes, Metacritic and TMDB each on or off (IMDb only by default).
- Content: "Only titles you can watch" (hides unreleased and in-cinema titles) and "Hide anime" (Search still finds it).
- Trailers are cropped to fill, never stretched.
- Trailer button only says "No trailer" when there really is none; the full-screen trailer retries once.
- Resting on Explore, Search or Library in Home's menu loads that page in advance.
- Home's artwork now follows the posters instantly however fast you scroll (the full image sharpens once you stop).

## v29
- Double Back to Home: a soft fade through black instead of a cut.

## v28
- Details: Trailer button. Its links are fetched when it gets focus and dropped when Details closes. OK plays the trailer full screen with sound; a trailer already playing in the background carries straight on. OK pauses, Left/Right skip 10 s, Back returns.
- Details: after 10 s without a key while the background trailer plays, the page fades away so the trailer plays in full view; any key brings it back.

## v27
- Screensaver: drop shadow and a soft dark corner behind the clock and date (only when the clock is on); fades away on any key; logo 20% smaller; never starts while a trailer plays.
- Details: the background trailer pauses on Cast & details / More like this (sound fades over 0.1 s) and resumes when you go back up.
- Explore and Library: info lines (runtime, age rating, ratings) are built for the whole page and its neighbours ahead of time.

## v26
- Rotten Tomatoes chips use Rotten Tomatoes' own fresh tomato and rotten splat icons.

## v25
- Rating chips with brand logos and colours: IMDb yellow badge, TMDB gradient logo, Rotten Tomatoes fresh tomato or rotten splat, Metacritic mark with the colour-coded Metascore.

## v24
- One navigation chevron everywhere (page arrows, Details up/down, Settings choices): 20% smaller, wider 120° angle.

## v23
- Art screensaver (Settings: start after, time per picture, Trending or My Library, clock, titles).
- Explore: word rows moved up; neighbouring lists preload; the blur keeps the last artwork; Home's menu preloads Explore; other lists are dropped on leaving.
- Settings > Ratings: IMDb (default), Rotten Tomatoes, Metacritic, TMDB, any mix or all off.
- Settings > Content: hide cinema-only films (no digital, disc or TV release yet on TMDB).
- Home menu: Left lands on the featured poster, Right does nothing, Down from Settings lands on the poster under the menu.

## v22
- Greeting: one fixed sequence. Words fade, Home builds hidden under the backdrop, Mirror waits until frames come evenly, then the backdrop fades away one step per frame (it can't jump to the end on a slow frame). Relaunching Mirror while Android kept it in memory greets from the start again. Timings go to the system log (tag MirrorGreeting).
- Double Back to Home works even while a screen is still animating (it was ignored then, which was nearly always).
- Play the first source: the source list never shows, Play goes straight to the player's loading spinner (the list appears only if nothing playable is found).
- Skip the Details page (Settings > Playback): OK on a poster plays it; series play the episode you're on or the next one.
- File size shown on each source. Watched marks on episodes (and a progress line along the bottom of part-watched ones) and on movies' Details.
- Audio language (English by default) and subtitles (off by default) in Settings > Playback; 12 or 24-hour clock in Appearance.

## v21
- Greeting: the greeting's own backdrop now stays on top until the very end, with Home fully built and drawn underneath, then fades away so everything on Home (hero, clock, menu, posters, arrow) fades in together.

## v20
- Cache: downloaded update files (about 49 MB each) were never deleted and made up most of the cache. They're now removed at every launch and before each download. A cache guard runs at launch and every hour: images stay capped at 80 MB (least recently used go first), and anything else over 40 MB is trimmed oldest first. Settings > Clear cache now shows and clears the whole cache folder.
- Greeting: Home is built, invisibly, only once its titles, hero art, logo and first posters are decoded, so the single fade-in can't show the hero ahead of the rest.

## v19
- Greeting: after the words fade, only the blurred backdrop shows for a moment, then everything on Home (hero art, clock, menu, posters) fades in together. The hero art, its logo and the first page of posters are loaded during the greeting.
- Cast pages: no black gap after the portrait lands. A page fetched ahead is complete from its first frame; one that arrives late fades in.

## v18
- Settings is brighter: the blurred artwork behind it (like Explore and Search) instead of black, lighter descriptions and section names, a slightly brighter focus box.

## v17
- Trailers: when a 4K trailer fails to start or breaks part way, Mirror falls back to the same trailer at 1080p (carrying on from the same moment).

## v16 (smooth Details, watch rules, skip intro)
- Details opens smoothly the first time: titles are fetched ahead when focus rests on them anywhere (Home, Explore, Library, Search, cast pages, More like this); if you open one faster than that, the page waits for the expanding picture to finish before it builds; the cast and More like this pages are built only after the opening settles.
- Watch progress has new rules: a title counts as started after 2 minutes really played (1 minute for videos under 30 minutes), so a quick look leaves no trace; it counts as finished when the credits begin (IntroDB) or else at 90% of a movie, or 2 minutes before the end of an episode. A finished episode makes Play on the series move on to the next episode. Fixed: Resume never showed for movies.
- IntroDB: Skip intro / Skip recap button in the player where IntroDB has timings (Settings > Playback > Skip intros and recaps: Show a button, Automatically, Off).

## v15 (trailer fix)
- Trailers try every way YouTube offers to play them (the iPhone client's separate files first, then the Vision Pro client's, then HLS, then a combined file) until one shows a picture, and if one breaks part way the next carries on from the same moment. A failed lookup is retried after 5 minutes instead of 3 hours.
- Settings > About > Trailer test: plays two known trailers in the background and shows every step on screen.

## v14 (smooth first cast open)
- Opening a cast member's page the first time no longer stutters: when a cast photo stays focused for a quarter second, Mirror fetches that person's page ahead (details, portrait, background, first posters). If you open it faster than that, the page waits for the photo to finish travelling before it builds.

## v13 (Explore filters)
- Explore's filters combine: pick a list (Popular, Trending, Now playing, Top rated, Upcoming, New releases, Hidden gems) and a genre, e.g. Popular + Crime. The genre row starts with All (the default). TMDB's list endpoints can't filter by genre, so with a genre chosen they become matching discover queries (same sort and date window).
- Every row shows its own choice in white. Moving up or down between the list and genre rows lands on the nearest word on screen.
- All three rows use one text size; the line under All / Movies / Series is gone. The rows are paged like the poster rows, with arrows and soft edge fades when more words are off screen.

## v12 (trailer into Details)
- Opening a title while its trailer plays (Home, Explore or More like this) now expands the trailer itself into the Details page: the same opening animation, with the moving trailer in place of the artwork, and no fade to the artwork and back.
- Settings > Trailers > On Details describes this, including More like this.

## v11 (fix)
- Cast pages and Details open instantly again. v10 checked every title for explicit content before showing the page; now the page appears at once and explicit titles drop out a moment later, keeping focus where it was. List pages never wait more than 1.2 s for the check.

## v10 (round 10: trailer timing, drop-downs, content filters, fixes)
- Fixed: cast members and More like this posters couldn't be opened. A normal press was being read as a hold; the hold now needs 350 ms and those rows treat a hold as a press.
- Trailers: each place has its own start time (Off, Instant, 1 to 30 s): Home, Explore, Details and the More like this heroes (new). A trailer playing on Home or Explore carries on into the Details background when Details trailers are on. Sound: On, Quieter (50%) or Mute. Fixed trailers stopping after a few seconds (the video is now fetched in 3 MB pieces).
- Settings: Title logos is a drop-down with Home, Explore and Details each on or off; with Details off, Details shows the title as text. Player is a drop-down (ExoPlayer, libVLC, External); External opens Android's own app chooser and remembers the pick.
- New Content section: Explicit titles (hidden by default; R-rated films still show) and Unreleased titles (shown by default; Explore's Upcoming always shows them). Details marks titles that aren't out yet ("Coming 15 Dec 2027", button "Not out yet").

## v9 (round 9: trailers)
- Trailers on Home (while focus rests on a poster), Explore and the Details background. After the delay set in Settings the trailer fades in over the artwork, the hero's logo fades out, and at the end it fades back to the artwork. If no trailer can play, the artwork simply stays.
- Source: the trailer TMDB lists for the title (YouTube), played directly by Mirror's own player with no YouTube player, logo or overlay. The tallest non-HDR video the box can decode is picked, up to 4K, or 1080p by setting.
- Settings > Trailers: on Home, on Explore, on Details; start after (Instant, or 1 to 30 seconds); sound on or muted; quality 4K or 1080p.

## v8 (round 8: Settings, player polish, speed, Episodes fixes)
- Episodes: fixed the freeze and crash on very long seasons (Doraemon): only the rows near focus exist, and seasons are parsed off the main thread. Holding Left/Right flicks straight through seasons without stalling; the season names slide faster; the current season loads first, its neighbours after.
- Settings: redesigned with sections (Appearance, Playback, Sounds, Addons, Data, Profile, About) and new options: greeting on/off, title logos on artwork, Home artwork timing (off, 5 s to 60 s), IMDb ratings on/off, episode details, player (ExoPlayer, libVLC, External, with the external app chosen once and remembered), play the first source, try the next source after 5 s to 1 min, clock in the player, subtitle size, sounds (Normal, Quiet, Off), clear image cache, delete watch progress, Library or all data (each asks first). The outline highlight is now always on.
- Player: no navigation sounds; nothing is drawn over the picture while playing with the controls hidden; new skip-10 icons; no engine name; a short fade-and-ease exit.
- Watch progress: Details shows "Resume" for part-watched movies, and "Resume S2 E5" for series (the last episode played). Holding OK on Play or an episode opens the source list.
- Back twice quickly goes straight Home. The navigation sound only plays when something actually moves.
- Home: Left stops at the first poster (Up goes to the menu); no leftover highlight on the menu.
- Explore: All / Movies / Series, then a row of lists (Popular, Trending, Now playing, Top rated, Upcoming, New releases, Hidden gems), then the genres. Changing section replaces the posters instead of sliding them. The info line is preloaded and appears in one piece.
- Instant artwork everywhere: backgrounds and artwork show a small version the moment focus moves and the full image fades in over it. Library's artwork uses a smaller file; Library logos are preloaded.

## v7 (round 7: paged rows, Library details, cast photo morph)
- Rows page instead of sliding with every press: focus walks across what's on screen and the next page slides in at the end. Pages line up with the edges (no half-cut posters) and nothing blurs or fades while moving. Home (11 posters a page, slightly larger), Cast, More like this and the person page all work this way, like Library, Explore and Search.
- Small arrows in the side margins show when Left or Right has another page (Home, Cast, More like this, person page, Library, Explore, Search). Explore's page marks are replaced by the arrows.
- Library: the artwork has no logo; the focused title's logo (or its name in white when there is none) sits level with the top of the artwork; the details column is one poster wider, so more of the synopsis shows.
- Search: the recent searches row under the posters is gone.
- Cast photos: opening a person no longer flashes an empty frame (the photo's own image travels under the large one, and the large one is loaded while you rest on the face). Coming back, the photo lands at its focused size so nothing jumps, and the glow and outline fade in instead of popping. The outline is no longer clipped at the top, and is now a soft translucent grey everywhere.
- Details back to a person page: the poster's own image fades in as the artwork shrinks, so it lands as the poster instead of vanishing.

## v6 (round 6: player, Library, Explore in one screen, fixed layouts)
- Home: holding an arrow glides smoothly (repeats are paced, the rail no longer restarts its ease each step, and the big artwork waits until you slow down); the clock, date and menu sit one poster gap right of the art with a fixed left edge, so the time no longer jerks when digits change; the date sits just under the time.
- Explore: one screen (round-4 mockup B): All / Movies / Series, then sections and genres in a sliding row, then 4 x 2 posters with the focused title's artwork, details and overview. The old menu is gone.
- Library: new screen. "Library" and All / Movies / Series top left, the focused title's artwork top right with its details to the left, two rows of eight large posters along the bottom with even 72 px margins and even gaps; Right past the last column turns the page.
- Details page: fixed layout. Logo 72 px from the left and top, details at fixed positions below it whatever the logo's size, buttons bottom left 72 px from the edges, and the full synopsis when it fits.
- Cast & details: the poster is centred top to bottom.
- IMDb: the rating chip uses the IMDb logo instead of the word (Details, Explore, Library).
- Episodes: every season is reachable; the season names slide so the selected one stays in place, earlier ones fading off to the left. The next two seasons each way and the thumbnails you'd land on are loaded ahead. The blurred background follows the focused episode instantly, even when scrolling fast.
- Player: redesigned. The picture keeps its shape (Fit, Zoom or Stretch); play controls centred with Audio and Subtitles on the left and Fit, Speed and Sources on the right; audio and subtitle track menus with subtitle size; resume where you stopped; Left/Right skip 10 s with the controls hidden and speed up while held; clock and "ends at" time; smaller buffer for low-RAM boxes. VLC is built in and takes over automatically when the box can't decode a stream (DTS or TrueHD audio, some MKV and AVI files). Settings > Player can pick VLC or another app instead.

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
