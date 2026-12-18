package im.wills.mirror.data

/**
 * Genre pages (round 14 mockups, behind Developer settings). Each genre is a TMDB genre id per type, and each
 * sub-genre a TMDB keyword (WuPlay's approach: one Discover query per tap). Every sub-genre here was checked on
 * 2026-12-18 to return at least 40 titles for films or series. Anime is Animation in Japanese and is kept out of the
 * other genres (Animation included).
 */
class Sub(val name: String, val keyword: Int)
class GenreDef(val name: String, val movie: Int?, val tv: Int?, val subs: List<Sub>, val anime: Boolean = false)

object Genres {
    val all = listOf(
        GenreDef("Action", 28, 10759, listOf(Sub("Spy", 470), Sub("Heist", 10051), Sub("Kung fu", 780), Sub("Martial arts", 779), Sub("Survival", 10349), Sub("Superhero", 9715), Sub("Kaiju", 161791), Sub("Sword fight", 9725), Sub("Hitman", 2708), Sub("Revenge", 9748), Sub("Terrorism", 13015))),
        GenreDef("Adventure", 12, 10759, listOf(Sub("Treasure hunt", 6956), Sub("Jungle", 10787), Sub("Pirate", 12988), Sub("Quest", 207372), Sub("Road trip", 7312), Sub("Survival", 10349), Sub("Time travel", 4379), Sub("Expedition", 1963))),
        GenreDef("Animation", 16, 16, listOf(Sub("Stop motion", 10121), Sub("Computer animation", 10159), Sub("Musical", 4344), Sub("Talking animal", 267848), Sub("Fairy tale", 3205), Sub("Superhero", 9715), Sub("Based on comic", 9717))),
        GenreDef("Anime", 16, 16, listOf(Sub("Mecha", 10046), Sub("Isekai", 237451), Sub("Shounen", 207826), Sub("Shoujo", 206437), Sub("Magical girl", 292887), Sub("Slice of life", 9914), Sub("Samurai", 1462), Sub("Sports", 6075)), anime = true),
        GenreDef("Comedy", 35, 35, listOf(Sub("Parody", 9755), Sub("Satire", 8201), Sub("Dark comedy", 10123), Sub("Buddy comedy", 167541), Sub("Mockumentary", 11800), Sub("High school", 6270), Sub("Road trip", 7312))),
        GenreDef("Crime", 80, 80, listOf(Sub("Heist", 10051), Sub("Detective", 703), Sub("Mafia", 10391), Sub("Serial killer", 10714), Sub("Police", 6149), Sub("Gangster", 3149), Sub("Drug cartel", 10175), Sub("Prison", 378), Sub("Con artist", 10453))),
        GenreDef("Documentary", 99, 99, listOf(Sub("True crime", 33722), Sub("Nature", 18330), Sub("Music documentary", 246377), Sub("Sports", 6075), Sub("Biography", 5565), Sub("History", 282633), Sub("Food", 10637))),
        GenreDef("Drama", 18, 18, listOf(Sub("Based on true story", 9672), Sub("Biography", 5565), Sub("Coming of age", 10683), Sub("Family drama", 12279), Sub("Courtroom", 33519), Sub("Sports", 6075), Sub("Period drama", 15060), Sub("Addiction", 6782), Sub("Political", 264792))),
        GenreDef("Family", 10751, 10751, listOf(Sub("Christmas", 207317), Sub("Talking animal", 267848), Sub("Fairy tale", 3205), Sub("Dog", 15162), Sub("Magic", 2343), Sub("Coming of age", 10683))),
        GenreDef("Fantasy", 14, 10765, listOf(Sub("Magic", 2343), Sub("Dragon", 12554), Sub("Sword and sorcery", 234213), Sub("Fairy tale", 3205), Sub("Witch", 616), Sub("Mythology", 2035), Sub("Vampire", 3133), Sub("Parallel world", 33465))),
        GenreDef("History", 36, null, listOf(Sub("World war ii", 1956), Sub("Ancient rome", 5049), Sub("Medieval", 161257), Sub("Biography", 5565), Sub("Cold war", 2106), Sub("19th century", 207928), Sub("Civil war", 393))),
        GenreDef("Horror", 27, null, listOf(Sub("Haunted house", 3358), Sub("Zombie", 12377), Sub("Slasher", 12339), Sub("Supernatural", 6152), Sub("Possession", 9712), Sub("Vampire", 3133), Sub("Found footage", 163053), Sub("Body horror", 283085), Sub("Folk horror", 209568), Sub("Creature", 13031))),
        GenreDef("Music", 10402, null, listOf(Sub("Musical", 4344), Sub("Concert", 6029), Sub("Biography", 5565), Sub("Band", 311916), Sub("Hip-hop", 898), Sub("Dance", 1691))),
        GenreDef("Mystery", 9648, 9648, listOf(Sub("Whodunit", 12570), Sub("Detective", 703), Sub("Murder", 9826), Sub("Missing person", 156091), Sub("Conspiracy", 10410), Sub("Amnesia", 1453))),
        GenreDef("Romance", 10749, null, listOf(Sub("Love triangle", 128), Sub("First love", 157303), Sub("Forbidden love", 3691), Sub("Wedding", 13027), Sub("Period drama", 15060))),
        GenreDef("Sci-Fi", 878, 10765, listOf(Sub("Space", 9882), Sub("Time travel", 4379), Sub("Alien", 9951), Sub("Dystopia", 4565), Sub("Cyberpunk", 12190), Sub("Robot", 14544), Sub("Post-apocalyptic future", 4458), Sub("Time loop", 10854), Sub("Alien invasion", 14909))),
        GenreDef("Thriller", 53, null, listOf(Sub("Psychological thriller", 12565), Sub("Conspiracy", 10410), Sub("Spy", 470), Sub("Kidnapping", 1930), Sub("Erotic thriller", 207767), Sub("Survival", 10349), Sub("Serial killer", 10714), Sub("Hostage", 1562))),
        GenreDef("War", 10752, 10768, listOf(Sub("World war ii", 1956), Sub("World war i", 2504), Sub("Vietnam war", 2957), Sub("Military", 162365), Sub("Resistance", 836), Sub("Prisoner of war", 1968))),
        GenreDef("Western", 37, 37, listOf(Sub("Gunslinger", 75), Sub("Outlaw", 9503), Sub("Bounty hunter", 801), Sub("Cowboy", 155291), Sub("Revenge", 9748))),
    )
    /** The first entries of every sub-genre column: how the whole genre is sorted. */
    val sorts = listOf("Popular", "Latest", "Top rated")

    /** The Discover queries for a genre, a sort or sub-genre (index into sorts + subs), and "movie" / "tv" / "all". */
    fun defs(g: GenreDef, pick: Int, type: String): List<RowDef> {
        val today = java.time.LocalDate.now().toString()
        val types = when (type) { "movie" -> listOf("movie"); "tv" -> listOf("tv"); else -> listOf("movie", "tv") }
        return types.mapNotNull { t ->
            val gid = (if (t == "movie") g.movie else g.tv) ?: return@mapNotNull null
            val movie = t == "movie"
            val p = HashMap<String, String>()
            p["with_genres"] = "$gid"
            if (g.anime) p["with_original_language"] = "ja" else p["without_keywords"] = "210024"
            when (pick) {
                0 -> { p["sort_by"] = "popularity.desc"; p["vote_count.gte"] = if (movie) "50" else "30" }
                1 -> { p["sort_by"] = if (movie) "primary_release_date.desc" else "first_air_date.desc"; p[if (movie) "primary_release_date.lte" else "first_air_date.lte"] = today; p["vote_count.gte"] = if (movie) "25" else "15" }
                2 -> { p["sort_by"] = "vote_average.desc"; p["vote_count.gte"] = if (movie) "300" else "200" }
                else -> { p["sort_by"] = "popularity.desc"; p["vote_count.gte"] = "10"; p["with_keywords"] = "${g.subs[pick - 3].keyword}" }
            }
            RowDef("genre", g.name, "/discover/$t", t, p)
        }
    }

    fun pickName(g: GenreDef, pick: Int) = if (pick < 3) sorts[pick] else g.subs[pick - 3].name
}
