package ru.hhautoapply

/** Исключения действуют и в выдаче, и при уточнении названия на странице вакансии. */
internal class SiteFilter(private val include: List<String>, private val exclude: List<String>,
                          private val reviews: Int, private val superJob: Boolean) {
    private val reviewed = mutableSetOf<String>()
    private val related = Regex("""\b(аналити[кч]|анализ[ау]? данных|исследовател|математик|статистик|данных|алгоритм|антифрод|моделирован|data\b|analyst|research|scientist|artificial intelligence|нейро|машинн)""", RegexOption.IGNORE_CASE)
    fun borderline(id: String) = id in reviewed

    fun reject(id: String, title: String, queryMatches: Boolean, listing: Boolean = false): String? {
        if (title.isBlank()) return if (listing) null else "Название вакансии не найдено"
        Text.titleRejection(title, emptyList(), exclude)?.let { return it }
        val reason = Text.titleRejection(title, include, emptyList()) ?: return null
        if (!superJob || reviews == 0 || !(queryMatches || related.containsMatchIn(title))) return reason
        if (!borderline(id) && reviewed.size >= reviews) return "Исчерпан лимит проверок спорных названий ($reviews)"
        reviewed += id
        return null
    }
}
