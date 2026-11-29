package dev.relay.tv.data

object KidsAge {
    const val AGE_6 = 6
    const val AGE_9 = 9
    private val PRESCHOOL_WORDS = listOf(
        "PRESCHOOL", "PRE SCHOOL", "TODDLER", "TODDLERS", "NURSERY", "NICK JR", "NICKELODEON JR",
        "DISNEY JR", "DISNEY JUNIOR", "COCOMELON", "PEPPA", "BLUEY", "PAW PATROL", "SESAME",
        "TELETUBBIES", "POCOYO", "JUNIOR", "JR", "BABY",
    )

    private val KIDS_CAT_WORDS = listOf(
        "KIDS", "KID", "CHILDREN", "CHILD", "CARTOON", "CARTOONS", "TOON", "TOONS",
        "NICKELODEON", "POGO", "HUNGAMA", "DISNEY", "PIXAR",
    )

    private val FAMILY_ANIMATION_WORDS = listOf(
        "FAMILY", "ANIMATION", "ANIMATED",
    )

    private val BLOCKED_WORDS = listOf(
        "HORROR", "CRIME", "TRUE CRIME", "THRILLER", "WAR", "ADULT", "XXX", "18+",
        "EROTIC", "ZOMBIE", "SLASHER", "SLASHERS", "NOIR", "GORE",
    )

    private val BLOCKED_TMDB_GENRES = setOf(27, 80, 53, 10752, 10768)
    private val SAFE_TMDB_GENRES = setOf(16, 10751, 10762)
    private val SAFE_PG_GENRE_NAMES = setOf(
        "animation", "family", "kids", "adventure", "fantasy", "comedy", "music", "musical",
        "science fiction", "sci-fi", "sci-fi & fantasy", "action & adventure",
    )

    private fun wordStr(s: String): String = " " + ContentKinds.normalizeWords(s) + " "

    private fun hasAnyWord(padded: String, words: List<String>): Boolean =
        words.any { w -> padded.contains(" $w ") }

    private fun isBlocked(
        titleWords: String,
        catWords: String,
        genres: List<String>,
        genreIds: List<Int>,
    ): Boolean {
        if (genreIds.any { it in BLOCKED_TMDB_GENRES }) return true
        if (hasAnyWord(titleWords, BLOCKED_WORDS) || hasAnyWord(catWords, BLOCKED_WORDS)) return true
        if (genres.any { g -> hasAnyWord(wordStr(g), BLOCKED_WORDS) }) return true
        return false
    }

    /** Convenience check on a TMDB recommendation using its `adult` flag and `genre_ids`. */
    fun isTmdbRecAllowedForKids(rec: Tmdb.Rec): Boolean =
        !rec.adult && rec.genreIds.none { it in BLOCKED_TMDB_GENRES }

    // ---------- Year of birth (the age goes up every 1 January) ----------

    /** Oldest age a kids profile can have; an older child is counted as 17. */
    const val MAX_KID_AGE = 17

    fun currentYear(): Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

    /** The child's age in [year]: the year minus the year of birth, from 0 to 17. Null when unset or in the future. */
    fun ageFromBirthYear(birthYear: Int, year: Int = currentYear()): Int? =
        if (birthYear <= 0 || birthYear > year) null else (year - birthYear).coerceAtMost(MAX_KID_AGE)

    /**
     * The age gate for [p]: null when it is not a kids profile, [BLOCKED] when it is one without a year
     * of birth (nothing may be shown or played until a parent sets it), otherwise the age.
     */
    fun gateOf(p: Profile?, year: Int = currentYear()): Int? {
        if (p == null || !p.kids) return null
        return ageFromBirthYear(p.birthYear, year) ?: BLOCKED
    }

    const val BLOCKED = -1

    /** Years offered when setting a year of birth: this year back to 17 years ago. */
    fun birthYearChoices(year: Int = currentYear()): List<Int> = (year downTo year - MAX_KID_AGE).toList()

    /** "Born 2018 · age 8, goes up on 1 January". */
    fun birthYearLabel(birthYear: Int, year: Int = currentYear()): String {
        val age = ageFromBirthYear(birthYear, year) ?: return "Not set"
        return "Born $birthYear · age $age, goes up on 1 January"
    }

    /**
     * The youngest age a certificate is meant for, finer than [minAgeForCert]: G, U and TV-G are 0,
     * TV-Y7 is 7, PG is 9, 12A is 12, PG-13 is 13, TV-14 is 14, R, TV-MA and India's A are 18.
     * Null when unrated or unknown.
     */
    private fun certAge(cert: String): Int? {
        val raw = cert
        val c = raw.replace("US:", "").replace("U.S.:", "").trim()
        val compact = c.replace("-", "").replace(" ", "")
        return when (compact) {
            "G", "TVY", "TVG", "U", "AL", "ALL", "L", "0", "0+", "E", "C", "TP" -> 0
            "3", "3+" -> 3
            "4", "4+" -> 4
            "6", "6+" -> 6
            "TVY7", "TVY7FV", "Y7", "7", "7+", "UA7+", "U/A7+", "PG7" -> 7
            "C8", "8", "8+" -> 8
            "PG" -> 9
            // TV-PG covers a lot (Gemini's review of the age map): from 11, like the tweens tier.
            "TVPG" -> 11
            "10", "10+", "PG10" -> 10
            "11", "11+" -> 11
            "12", "12+", "12A", "PG12", "UA", "U/A" -> 12
            "PG13", "13", "13+", "UA13+", "U/A13+", "M" -> 13
            "TV14", "14", "14+", "14A" -> 14
            "15", "15+", "MA15+" -> 15
            "16", "16+", "UA16+", "U/A16+" -> 16
            "17", "17+" -> 17
            "R", "TVMA", "NC17", "A", "18", "18+", "X", "XX", "XXX", "MA", "R18", "AO", "R21", "21", "21+" -> 18
            else -> compact.removeSuffix("+").takeIf { it.length in 1..2 && it.all(Char::isDigit) }?.toIntOrNull()
        }
    }

    sealed interface Rating {
        data class Age(val minimum: Int) : Rating
        object Unrated : Rating
        object Unknown : Rating
    }

    fun ratingOf(certificate: String?): Rating {
        val value = certificate.orEmpty().trim().uppercase()
            .removePrefix("US:").removePrefix("U.S.:").trim()
        if (value.replace(" ", "").replace("-", "") in UNRATED) return Rating.Unrated
        return certAge(value)?.let { Rating.Age(it) } ?: Rating.Unknown
    }

    private val UNRATED = setOf("", "NR", "UNRATED", "NOTRATED", "N/A", "NONE")

    /** Prefer stronger evidence and keep the stricter age when providers disagree. */
    fun preferredCertificate(saved: String?, incoming: String?): String? {
        fun rank(value: String?): Int = when (val rating = ratingOf(value)) {
            is Rating.Age -> rating.minimum + 2
            Rating.Unknown -> 1
            Rating.Unrated -> 0
        }
        val candidate = incoming?.takeIf { it.isNotBlank() } ?: return saved
        return if (saved.isNullOrBlank() || rank(candidate) > rank(saved)) candidate else saved
    }

    /** Returns the youngest eligible age, or null when the title is hidden. */
    fun minAge(
        title: String,
        categoryName: String,
        certification: String? = null,
        genres: List<String> = emptyList(),
        genreIds: List<Int> = emptyList(),
        adult: Boolean = false,
        /** A parent approved this one title for the child: allowed without a certificate, even past a blocked word. */
        approvedTitle: Boolean = false,
        /** A parent approved its whole category: titles without a certificate are allowed, blocked words still count. */
        approvedCategory: Boolean = false,
    ): Int? {
        if (adult) return null
        val tw = wordStr(title)
        val cw = wordStr(categoryName)
        val rating = ratingOf(certification)
        if ((!approvedTitle || rating is Rating.Age) && isBlocked(tw, cw, genres, genreIds)) return null
        val cert = (rating as? Rating.Age)?.minimum
        if (cert == null) {
            return if (approvedTitle || (approvedCategory && rating == Rating.Unrated)) 0 else null
        }
        if (cert > MAX_KID_AGE) return null
        val lowerGenres = genres.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val hasKidsOrFamilyGenre = genreIds.any { it in SAFE_TMDB_GENRES } || lowerGenres.any { it in setOf("animation", "family", "kids") }
        val explicitKidsCat = hasAnyWord(cw, PRESCHOOL_WORDS) || hasAnyWord(cw, KIDS_CAT_WORDS)
        val explicitFamilyCat = hasAnyWord(cw, FAMILY_ANIMATION_WORDS)
        // PG-type certificates on a title whose genres don't suit children wait until 13.
        if (cert in 9..12) {
            val pgOk = explicitKidsCat || explicitFamilyCat || hasKidsOrFamilyGenre ||
                lowerGenres.isEmpty() || lowerGenres.any { it in SAFE_PG_GENRE_NAMES }
            if (!pgOk) return 13
        }
        return cert
    }

    /**
     * What a title without a certificate would suit, judged from its name, category and genres. Only a
     * suggestion shown to a parent reviewing it: such titles stay hidden until approved.
     */
    fun suggestedAge(title: String, categoryName: String, genres: List<String> = emptyList()): Int? {
        val tw = wordStr(title)
        val cw = wordStr(categoryName)
        if (isBlocked(tw, cw, genres, emptyList())) return null
        val lower = genres.map { it.trim().lowercase() }
        return when {
            hasAnyWord(tw, PRESCHOOL_WORDS) || hasAnyWord(cw, PRESCHOOL_WORDS) -> 0
            hasAnyWord(cw, KIDS_CAT_WORDS) || lower.contains("kids") -> AGE_6
            hasAnyWord(cw, FAMILY_ANIMATION_WORDS) || lower.any { it == "animation" || it == "family" } -> AGE_9
            else -> null
        }
    }

    /** What a category's name says on its own, for skipping the per-title work in general categories. */
    data class CategoryCues(val blocked: Boolean, val forChildren: Boolean)

    fun categoryCues(categoryName: String): CategoryCues {
        val cw = wordStr(categoryName)
        val blocked = hasAnyWord(cw, BLOCKED_WORDS)
        val forChildren = hasAnyWord(cw, PRESCHOOL_WORDS) || hasAnyWord(cw, KIDS_CAT_WORDS) ||
            hasAnyWord(cw, FAMILY_ANIMATION_WORDS) || cw.contains(" ANIME ")
        return CategoryCues(blocked, forChildren)
    }

    data class Group(val id: String, val label: String, val from: Int, val to: Int)

    val GROUPS = listOf(
        Group("kids", "For kids (0–9)", 0, 9),
        Group("preteens", "For pre-teens (10–12)", 10, 12),
        Group("teens", "For teens (13–17)", 13, MAX_KID_AGE),
    )

    fun groupOf(age: Int): Group? = GROUPS.firstOrNull { age in it.from..it.to }

    fun groupsFor(age: Int): List<Group> = GROUPS.asReversed().filter { it.from <= age }
}
