package ru.hhautoapply

/** Разбираем и старые списки из настроек, и текст, вставленный перед запуском. */
internal object SearchQueries {
    private val spaces = Regex("""[\s\u00a0]+""")
    private val parts = Regex("""(?:[^,;，；"«(]++|"[^"]*"|«[^»]*»|\([^)]*\)|["«(])++""")

    fun parse(raw: String): List<String> = raw.lineSequence()
        .flatMap { parts.findAll(it) }
        .map { spaces.replace(it.value, " ").trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .toList()

    // Считаем байты готового адреса, включая кодирование кириллицы.
    fun tooLong(url: String) = url.toByteArray(Charsets.UTF_8).size > 2000
}

internal class SearchTooLong(val httpError: Boolean) : Exception()
