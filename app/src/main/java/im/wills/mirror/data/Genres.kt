package im.wills.mirror.data

/**
 * Explore's genres (longer list, v40). Each genre is a TMDB genre id per type, and each sub-genre one or more TMDB
 * keywords (one Discover query per pick). Every sub-genre was checked on 2026-12-22 to return at least 40 titles
 * (Reality 20). Anime is Animation in Japanese and is kept out of the other genres (Animation included).
 */
/** [keywords]: TMDB keyword ids joined by | (any of them), the main one first. */
class Sub(val name: String, val keywords: String)
/** [tvKeyword]: TMDB has no such genre for series, so its keyword finds them instead. */
class GenreDef(val name: String, val movie: Int?, val tv: Int?, val subs: List<Sub>, val anime: Boolean = false, val tvKeyword: String? = null) {
    val hasTv get() = tv != null || tvKeyword != null
}

object Genres {
    val all = listOf(
        GenreDef("Action", 28, 10759, listOf(
            Sub("Spy", "470|5265"), Sub("Heist", "10051"), Sub("Kung fu", "780"), Sub("Martial arts", "779"), Sub("Survival", "10349"), Sub("Superhero", "9715"), Sub("Kaiju", "161791|11100"), Sub("Sword fight", "9725"),
            Sub("Hitman", "2708|782"), Sub("Revenge", "9748"), Sub("Terrorism", "13015"), Sub("Alien", "9951|14909"), Sub("Kidnapping", "1930"), Sub("Gunfight", "12371|10950"), Sub("Robbery", "642|15363"), Sub("Hero", "1701"),
            Sub("Undercover", "1568|11199"), Sub("Post-apocalyptic", "4458"), Sub("Secret agent", "4289|383851"), Sub("Samurai", "1462"), Sub("Vigilante", "7002"), Sub("Yakuza", "1794"), Sub("Military", "162365"), Sub("Ninja", "10278"),
            Sub("FBI", "1812"), Sub("Disaster", "10617|5096"), Sub("Wuxia", "184656"), Sub("Mercenary", "3070"), Sub("Special forces", "15218|11219|15248"), Sub("Buddy cop", "167316"), Sub("One man army", "13116"), Sub("Street racing", "9666|830"),
            Sub("Prison break", "9777|191047"),
        )),
        GenreDef("Adventure", 12, 10759, listOf(
            Sub("Treasure hunt", "6956|1454"), Sub("Jungle", "10787"), Sub("Pirate", "12988"), Sub("Quest", "207372"), Sub("Road trip", "7312"), Sub("Survival", "10349"), Sub("Time travel", "4379"), Sub("Expedition", "1963"),
            Sub("Deserted island", "155746|2041"), Sub("Dinosaur", "12616"), Sub("Africa", "3513|409"), Sub("Fantasy world", "170362"), Sub("Sea voyage", "3799|188280|3180"), Sub("Space travel", "3801"), Sub("Desert", "18034"), Sub("Underwater", "14785|339"),
            Sub("Swashbuckler", "157186"), Sub("Mountain", "159212|1262"), Sub("Wilderness", "3593"), Sub("Shipwreck", "2580"), Sub("Archaeology", "41586|383073"), Sub("Ancient Egypt", "157894|1160"),
        )),
        GenreDef("Animation", 16, 16, listOf(
            Sub("Stop motion", "10121"), Sub("Computer animation", "10159|278823"), Sub("Musical", "4344"), Sub("Talking animal", "267848|11477"), Sub("Fairy tale", "3205"), Sub("Superhero", "9715"), Sub("Based on comic", "9717"), Sub("Cartoon", "6513"),
            Sub("Adult animation", "161919"), Sub("Christmas", "207317"), Sub("Friendship", "6054"), Sub("Magic", "2343"), Sub("Dog", "15162"), Sub("Surreal", "3307|9887"), Sub("Based on children's book", "15101"), Sub("Cat", "977"),
            Sub("Robot", "14544"), Sub("Based on toy", "10542"), Sub("Princess", "7376"), Sub("Monster", "1299"), Sub("Space", "9882"), Sub("Parody", "9755"), Sub("Dragon", "12554"), Sub("Dinosaur", "12616"),
            Sub("Based on video game", "41645"), Sub("Claymation", "197065"), Sub("Hand drawn", "234662|383507"),
        )),
        GenreDef("Anime", 16, 16, listOf(
            Sub("Mecha", "10046|10891"), Sub("Isekai", "237451"), Sub("Shounen", "207826"), Sub("Shoujo", "206437"), Sub("Magical girl", "292887"), Sub("Slice of life", "9914"), Sub("Samurai", "1462"), Sub("Sports", "6075"),
            Sub("Based on manga", "13141"), Sub("School", "10873|6270|190116"), Sub("Supernatural", "6152"), Sub("Based on light novel", "319900"), Sub("Seinen", "195668"), Sub("Harem", "9194"), Sub("Super power", "33637"), Sub("Based on video game", "41645"),
            Sub("Demon", "15001"), Sub("Psychological", "272553|12565"), Sub("Romantic comedy", "9799|389245"), Sub("Martial arts", "779"), Sub("Detective", "703"), Sub("Dark fantasy", "177895"), Sub("Reincarnation", "5484"), Sub("Post-apocalyptic", "4458"),
            Sub("Gore", "10292"), Sub("Space", "9882|161176"), Sub("Time travel", "4379"), Sub("Cyberpunk", "12190"), Sub("Swordsman", "10491|1400"), Sub("Iyashikei", "291483"), Sub("Vampire", "3133"), Sub("Music", "283297|311916"),
            Sub("Idol", "287664|251523"), Sub("Ninja", "10278"), Sub("Food", "1918|10637"),
        ), anime = true),
        GenreDef("Comedy", 35, 35, listOf(
            Sub("Parody", "9755|11931"), Sub("Satire", "8201"), Sub("Dark comedy", "10123|383021"), Sub("Buddy comedy", "167541|15214"), Sub("Mockumentary", "11800"), Sub("High school", "6270"), Sub("Road trip", "7312"), Sub("Christmas", "207317"),
            Sub("Sitcom", "193171"), Sub("Musical", "4344"), Sub("LGBTQ", "158718"), Sub("Romantic comedy", "9799|389245"), Sub("Coming of age", "10683"), Sub("Stand-up", "9716"), Sub("Absurd", "309974|214655|3307"), Sub("Wedding", "13027"),
            Sub("Slapstick", "9253|386752"), Sub("College", "3616|13160"), Sub("Workplace", "210605|6282"), Sub("Dysfunctional family", "10041"), Sub("Mistaken identity", "10325"), Sub("Sketch comedy", "156203"), Sub("Screwball", "155457"), Sub("Stoner", "54169|10776"),
            Sub("Heist", "10051"), Sub("Vacation", "6876"), Sub("Body swap", "33721"), Sub("Action comedy", "247799"),
        )),
        GenreDef("Crime", 80, 80, listOf(
            Sub("Heist", "10051|15363|642"), Sub("Detective", "703"), Sub("Mafia", "10391"), Sub("Serial killer", "10714"), Sub("Police", "6149"), Sub("Gangster", "3149|10726"), Sub("Drug cartel", "10175|2149|2231"), Sub("Prison", "378"),
            Sub("Con artist", "10453|11454"), Sub("Murder", "161982|9826"), Sub("Film noir", "9807"), Sub("Based on true story", "9672"), Sub("Corruption", "417|11734"), Sub("Kidnapping", "1930"), Sub("True crime", "33722"), Sub("Neo-noir", "207268"),
            Sub("Organized crime", "10291"), Sub("Hitman", "2708"), Sub("Private detective", "155790|11168"), Sub("Undercover", "1568|11199"), Sub("FBI", "1812"), Sub("Lawyer", "10909"), Sub("Courtroom", "33519|11038"), Sub("Yakuza", "1794"),
            Sub("Blackmail", "1936"), Sub("Hostage", "1562"), Sub("Police procedural", "268067"), Sub("Whodunit", "12570"), Sub("Vigilante", "7002"), Sub("Nordic noir", "191820"), Sub("Cold case", "210662"), Sub("Forensics", "160313|157256"),
        )),
        GenreDef("Documentary", 99, 99, listOf(
            Sub("True crime", "33722|10714"), Sub("Nature", "18330|221355"), Sub("Music documentary", "246377|283297"), Sub("Sports", "6075|159290"), Sub("Biography", "5565"), Sub("History", "282633"), Sub("Food", "10637|1918"), Sub("Filmmaking", "50244|33490|350067"),
            Sub("Wildlife", "9902|18165|361118"), Sub("LGBTQ", "158718"), Sub("World War II", "1956"), Sub("Politics", "6078"), Sub("Football", "13042"), Sub("Art", "14893|2679"), Sub("Murder", "9826"), Sub("Religion", "11001|6158"),
            Sub("Comedy", "3485|9716"), Sub("Social issues", "194451|12425"), Sub("Travel", "9935"), Sub("Environment", "33577|2210|5769"), Sub("Space", "9882|160330"), Sub("Journalism", "917|5340"), Sub("Business", "12094|14737|592"), Sub("Health", "3721|1279|159315"),
            Sub("Conspiracy", "10410|11208"), Sub("Technology", "1576|310"), Sub("Ocean", "270|658"),
        )),
        GenreDef("Drama", 18, 18, listOf(
            Sub("Based on true story", "9672"), Sub("Biography", "5565"), Sub("Coming of age", "10683"), Sub("Family drama", "12279|10235|155294"), Sub("Courtroom", "33519|214780|222517"), Sub("Sports", "6075"), Sub("Period drama", "15060|195013"), Sub("Addiction", "6782|1803|7464"),
            Sub("Political", "298528|6078"), Sub("Based on novel", "818"), Sub("LGBTQ", "158718"), Sub("Friendship", "6054"), Sub("Romance", "9673|304976"), Sub("Infidelity", "1326|34094"), Sub("High school", "6270"), Sub("Medical", "208788|11612|13005"),
            Sub("Grief", "9872|697"), Sub("Based on play", "10181"), Sub("Marriage", "6038|5809"), Sub("Small town", "1415"), Sub("Prison", "378"), Sub("Mental illness", "41329|894"), Sub("Teen drama", "193400|296608"), Sub("Legal", "10909"),
            Sub("Musician", "4048|10229"), Sub("Illness", "10163|6564"), Sub("Religion", "11001"), Sub("Racism", "12425"), Sub("Journalism", "736|917"), Sub("Survival", "10349"), Sub("Poverty", "12987|190823"), Sub("Tragedy", "10614"),
            Sub("Boxing", "209476|2792"), Sub("Immigration", "2356|1900"), Sub("Royalty", "9920|4833"), Sub("Melodrama", "293016"), Sub("War", "273967"), Sub("Psychological drama", "309029"), Sub("Workplace", "6282"), Sub("Soap opera", "291959"),
        )),
        GenreDef("Family", 10751, 10751, listOf(
            Sub("Christmas", "207317"), Sub("Talking animal", "267848|11477"), Sub("Fairy tale", "3205"), Sub("Dog", "15162"), Sub("Magic", "2343"), Sub("Coming of age", "10683"), Sub("Musical", "4344"), Sub("Friendship", "6054"),
            Sub("Based on children's book", "15101"), Sub("Superhero", "9715"), Sub("Halloween", "3335"), Sub("Sports", "6075"), Sub("Santa Claus", "1991"), Sub("Live action and animation", "209220"), Sub("Princess", "7376"), Sub("Horse", "2673"),
            Sub("Cat", "977"), Sub("School", "10873"), Sub("Toys", "265589|10542"), Sub("Witch", "616"), Sub("Siblings", "380"), Sub("Monster", "1299"), Sub("Dragon", "12554"), Sub("Dinosaur", "12616"),
            Sub("Robot", "14544"), Sub("Family holiday", "6876|5767|1890"), Sub("Based on cartoon", "10244"),
        )),
        GenreDef("Fantasy", 14, 10765, listOf(
            Sub("Magic", "2343"), Sub("Dragon", "12554"), Sub("Sword and sorcery", "234213"), Sub("Fairy tale", "3205"), Sub("Witch", "616|40931"), Sub("Mythology", "2035|2036"), Sub("Vampire", "3133"), Sub("Parallel world", "33465|9820|245157"),
            Sub("Superhero", "9715|33637"), Sub("Time travel", "4379"), Sub("Monster", "1299"), Sub("Ghost", "162846"), Sub("Demon", "15001"), Sub("Fantasy world", "170362"), Sub("Princess", "7376"), Sub("Werewolf", "12564"),
            Sub("Wizard", "177912"), Sub("Dark fantasy", "177895"), Sub("Wuxia and xianxia", "234890|184656"), Sub("Curse", "10541"), Sub("Knight", "10466|10982"), Sub("Based on video game", "41645"), Sub("Angel", "290"), Sub("Reincarnation", "5484"),
            Sub("Genie and wishes", "4896|170731|190536"), Sub("Elves", "603|604"), Sub("Afterlife", "6155"), Sub("Gods", "9649|390526"), Sub("Mermaid", "5938"), Sub("Immortality", "4978"), Sub("Body swap", "33721"),
        )),
        GenreDef("History", 36, null, listOf(
            Sub("World War II", "1956"), Sub("Ancient Rome", "5049"), Sub("Medieval", "161257|41406"), Sub("Biography", "5565"), Sub("Cold War", "2106"), Sub("19th century", "207928"), Sub("Civil war", "393|179585"), Sub("Based on true story", "9672"),
            Sub("Period drama", "15060|195013"), Sub("1970s", "1228"), Sub("18th century", "160279"), Sub("Nazi", "2652|279911"), Sub("1960s", "208992"), Sub("Royalty", "9920|13084|2011"), Sub("1930s", "214548"), Sub("Bible", "3036|186|230097"),
            Sub("Politics", "6078"), Sub("Holocaust", "1739|1631"), Sub("World War I", "2504"), Sub("Revolution", "2020|4319"), Sub("17th century", "207941"), Sub("16th century", "208244"), Sub("Civil rights", "4098|12425"), Sub("Samurai", "1462"),
        ), tvKeyword = "15126"),
        GenreDef("Horror", 27, null, listOf(
            Sub("Haunted house", "3358"), Sub("Zombie", "12377"), Sub("Slasher", "12339"), Sub("Supernatural", "6152|256183"), Sub("Possession", "9712|161261"), Sub("Vampire", "3133"), Sub("Found footage", "163053"), Sub("Body horror", "283085"),
            Sub("Folk horror", "209568"), Sub("Creature", "13031|158126"), Sub("Serial killer", "10714"), Sub("Ghost", "162846"), Sub("Monster", "1299"), Sub("Gore", "10292|344603"), Sub("Halloween", "3335"), Sub("Demon", "15001"),
            Sub("Witch", "616|40931"), Sub("Survival horror", "50009|10349"), Sub("Alien", "9951"), Sub("Occult", "156174|3099"), Sub("Torture", "13006"), Sub("Cannibal", "14895|278235"), Sub("Cult", "6158|163055"), Sub("Anthology", "9706|250593"),
            Sub("Curse", "10541"), Sub("Werewolf", "12564"), Sub("Killer animals", "5160|223059|321335"), Sub("Gothic", "15032|33505"), Sub("Psychological horror", "295907"), Sub("Shark", "15097|2988"), Sub("Cabin in the woods", "13209|3623"), Sub("Exorcism", "2626"),
            Sub("Home invasion", "14903"), Sub("Asylum", "4924|11857|10323"), Sub("Clown", "3199|176691"), Sub("Killer doll", "10603|9707"), Sub("Cosmic horror", "215959|287274"),
        ), tvKeyword = "315058"),
        GenreDef("Music", 10402, null, listOf(
            Sub("Musical", "4344"), Sub("Concert", "6029|156205|318730"), Sub("Biography", "5565"), Sub("Band", "311916|18001"), Sub("Hip-hop", "898|897|4562"), Sub("Dance", "1691|246|733"), Sub("Rock", "11700|578|2570"), Sub("Music documentary", "246377"),
            Sub("Singer", "10229"), Sub("Musician", "4048"), Sub("Pop star", "3490|33922|2032"), Sub("Broadway", "156028|10181"), Sub("Classical", "5783|3537|1233"), Sub("Punk", "4470|276764"), Sub("Jazz", "1416|361038"), Sub("Based on true story", "9672"),
            Sub("Heavy metal", "5540"), Sub("Romance", "9673"), Sub("Country", "727|258828"), Sub("Opera", "2199"),
        ), tvKeyword = "283297"),
        GenreDef("Mystery", 9648, 9648, listOf(
            Sub("Whodunit", "12570"), Sub("Detective", "703"), Sub("Murder", "9826"), Sub("Missing person", "156091|10941"), Sub("Conspiracy", "10410"), Sub("Amnesia", "1453|11469"), Sub("Serial killer", "10714"), Sub("Supernatural", "6152"),
            Sub("Psychological", "12565|272553"), Sub("Ghost", "162846"), Sub("Murder investigation", "161982|158927"), Sub("Private detective", "155790|11168"), Sub("Film noir", "9807"), Sub("Small town", "1415"), Sub("Kidnapping", "1930"), Sub("Neo-noir", "207268"),
            Sub("Paranormal", "9853|15043|11627"), Sub("Family secrets", "6625|295809"), Sub("Haunted house", "3358"), Sub("Time travel", "4379|10854"), Sub("Island", "2041"), Sub("Sherlock Holmes", "273879"), Sub("Journalist", "736"), Sub("Cult", "6158"),
            Sub("Cosy mystery", "1735|231596"), Sub("Occult", "156174"), Sub("Police procedural", "268067"), Sub("Nordic noir", "191820"), Sub("Stalker", "6844"),
        )),
        GenreDef("Reality", null, 10764, listOf(
            Sub("Competition", "271|250845"), Sub("Game show", "4325"), Sub("Cooking", "1918|222083|18293"), Sub("Dating", "215119|13043"), Sub("Celebrity", "6562"), Sub("Travel", "9935"), Sub("Talent show", "8290|210417|186120"), Sub("Variety show", "194610"),
            Sub("Survival", "10349"), Sub("Drag", "824|171636"), Sub("Home renovation", "182804|203925"), Sub("Romance", "9673|6038"),
        )),
        GenreDef("Romance", 10749, null, listOf(
            Sub("Love triangle", "128"), Sub("First love", "157303"), Sub("Forbidden love", "3691|165086"), Sub("Wedding", "13027"), Sub("Period drama", "15060|195013"), Sub("Based on novel", "818"), Sub("LGBTQ", "158718|240305|258533|9833"), Sub("Christmas", "207317"),
            Sub("Musical", "4344"), Sub("Romantic comedy", "9799|389245"), Sub("Affair", "1326|34094|596"), Sub("Coming of age", "10683"), Sub("Marriage", "6038"), Sub("Paris", "90"), Sub("High school", "6270"), Sub("Wartime", "1956|273967"),
            Sub("Royalty", "3071|7376|9920"), Sub("Teen romance", "368947|188237|18425"), Sub("Small town", "1415"), Sub("Friends to lovers", "282988|12392"), Sub("Unrequited love", "10048"), Sub("Tragic love", "10703|186956|10614"), Sub("Illness", "6564|10163"), Sub("Summer romance", "13088|200129"),
            Sub("Time travel", "4379"), Sub("Holiday romance", "6876|284235"), Sub("Paranormal romance", "363666|3133"), Sub("Arranged marriage", "2692"), Sub("Second chance", "34004|160269"),
        ), tvKeyword = "9840"),
        GenreDef("Sci-Fi", 878, 10765, listOf(
            Sub("Space", "9882|252634"), Sub("Time travel", "4379"), Sub("Alien", "9951"), Sub("Dystopia", "4565"), Sub("Cyberpunk", "12190"), Sub("Robot", "14544"), Sub("Post-apocalyptic future", "4458"), Sub("Time loop", "10854"),
            Sub("Alien invasion", "14909"), Sub("Superhero", "9715"), Sub("Future", "11239|244256|2964"), Sub("Space travel", "3801|4040|14626"), Sub("Kaiju", "161791|11100"), Sub("Android", "803|679"), Sub("Mutant", "1852|2766"), Sub("Artificial intelligence", "310"),
            Sub("Zombie", "12377"), Sub("Experiment", "1706|386317"), Sub("Disaster", "10617|5096|12332"), Sub("Dinosaur", "12616"), Sub("Mad scientist", "10125"), Sub("Pandemic", "188973|17995|188957"), Sub("UFO", "9738|12553"), Sub("Mecha", "10046|10891"),
            Sub("Space station", "156039|252937"), Sub("Space opera", "161176"), Sub("Alien planet", "10158|3388"), Sub("Telepathy", "1475|5086|14742"), Sub("Virtual reality", "4563"), Sub("Space war", "3386|2902"), Sub("Mars", "839"), Sub("Clone", "402|11628"),
            Sub("Genetics", "163561|1718|6017"), Sub("Parallel universe", "243230|245157|336874"), Sub("Steampunk", "10028"),
        )),
        GenreDef("Thriller", 53, null, listOf(
            Sub("Psychological thriller", "12565"), Sub("Conspiracy", "10410"), Sub("Spy", "470|5265"), Sub("Kidnapping", "1930"), Sub("Erotic thriller", "207767"), Sub("Survival", "10349"), Sub("Serial killer", "10714"), Sub("Hostage", "1562"),
            Sub("Revenge", "9748"), Sub("Assassin", "782|2708"), Sub("Neo-noir", "207268"), Sub("Hospital", "13005|11612"), Sub("Terrorism", "13015"), Sub("Prison", "378|9777"), Sub("Stalker", "6844|10333"), Sub("On the run", "10562|10718|226499"),
            Sub("Missing person", "156091|10941"), Sub("Legal thriller", "254459|10909|11038"), Sub("Heist", "10051"), Sub("Obsession", "1523"), Sub("Blackmail", "1936"), Sub("Home invasion", "14903"), Sub("Paranoia", "2340"), Sub("Plane", "3800|12617"),
            Sub("Amnesia", "1453"), Sub("Cult", "6158"), Sub("Deadly game", "295702|220572|377367"), Sub("Train", "13008"), Sub("Femme fatale", "9016"), Sub("Virus", "188957|17995|188973"), Sub("Techno thriller", "298605|310"), Sub("Shark", "15097|2988"),
            Sub("Trapped", "18029|227951"), Sub("Hacker", "2157|303918|12361"), Sub("Political thriller", "209817"), Sub("Whistleblower", "209799|9665"), Sub("Family secrets", "6625"),
        ), tvKeyword = "316362"),
        GenreDef("War", 10752, 10768, listOf(
            Sub("World War II", "1956"), Sub("World War I", "2504"), Sub("Vietnam War", "2957"), Sub("Military", "162365|6092"), Sub("Resistance", "836|9904|174375"), Sub("Prisoner of war", "1968|267139"), Sub("Based on true story", "9672"), Sub("Nazi", "2652|279911"),
            Sub("Soldier", "13065"), Sub("Civil war", "393|179585"), Sub("Holocaust", "1739|1631"), Sub("Spy", "470|5265"), Sub("Battle", "14643|10141"), Sub("Iraq and Afghanistan", "15087|5939|3541"), Sub("Pacific war", "9525|3365"), Sub("Submarine", "339"),
            Sub("Air combat", "2533|3779|3203"), Sub("Korean War", "3264"),
        )),
        GenreDef("Western", 37, 37, listOf(
            Sub("Gunslinger", "75|163674"), Sub("Outlaw", "9503"), Sub("Bounty hunter", "801"), Sub("Cowboy", "155291"), Sub("Revenge", "9748"), Sub("Spaghetti western", "156212"), Sub("19th century", "207928"), Sub("Native american", "10322|1551"),
            Sub("Sheriff", "798|1502|11207"), Sub("Ranch", "2752|287700|15225"), Sub("Frontier", "9454|155573|298374"), Sub("Gunfight", "12371|10950|12965"), Sub("Gold", "1321|4542|8577"), Sub("Texas", "1556"), Sub("Horse", "2673"), Sub("Mexico", "534|2940"),
            Sub("Saloon", "1582"), Sub("Civil war", "179585|393"), Sub("Train robbery", "156120|13008"), Sub("Settlers", "3591|160522|34135"), Sub("Stagecoach", "33600"),
        )),
    )
    /** The first entries of every sub-genre column: how the whole genre is sorted. */
    val sorts = listOf("Popular", "Latest", "Top rated")

    /** The Discover queries for a genre, a sort or sub-genre (index into sorts + subs), and "movie" / "tv" / "all". */
    fun defs(g: GenreDef, pick: Int, type: String): List<RowDef> {
        val today = java.time.LocalDate.now().toString()
        val types = when (type) { "movie" -> listOf("movie"); "tv" -> listOf("tv"); else -> listOf("movie", "tv") }
        return types.flatMap { t ->
            val movie = t == "movie"
            val gid = if (movie) g.movie else g.tv
            val byWord = g.tvKeyword.takeIf { !movie && gid == null }
            if (gid == null && byWord == null) return@flatMap emptyList()
            val p = HashMap<String, String>()
            if (gid != null) p["with_genres"] = "$gid" else p["with_keywords"] = byWord!!
            if (g.anime) p["with_original_language"] = "ja" else p["without_keywords"] = "210024"
            when (pick) {
                0 -> { p["sort_by"] = "popularity.desc"; p["vote_count.gte"] = if (movie) "50" else "30" }
                1 -> { p["sort_by"] = if (movie) "primary_release_date.desc" else "first_air_date.desc"; p[if (movie) "primary_release_date.lte" else "first_air_date.lte"] = today; p["vote_count.gte"] = if (movie) "25" else "15" }
                2 -> { p["sort_by"] = "vote_average.desc"; p["vote_count.gte"] = if (movie) "300" else "200" }
                else -> { p["sort_by"] = "popularity.desc"; p["vote_count.gte"] = "10"; if (byWord == null) p["with_keywords"] = g.subs[pick - 3].keywords }
            }
            // TMDB can't mix "all of" and "any of" in one query, so a series genre found by keyword asks once per sub-genre keyword
            if (byWord != null && pick > 2) g.subs[pick - 3].keywords.split("|").map { RowDef("genre", g.name, "/discover/$t", t, p + ("with_keywords" to "$byWord,$it")) }
            else listOf(RowDef("genre", g.name, "/discover/$t", t, p))
        }
    }

    fun pickName(g: GenreDef, pick: Int) = if (pick < 3) sorts[pick] else g.subs[pick - 3].name
}
