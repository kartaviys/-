package ru.hhautoapply

data class AgentEntry(
    val key: String, val name: String, val group: String, val login: String?,
    val note: String = "", val checked: Boolean = true,
) {
    val channel get() = when (key) {
        "hh" -> "hh_site"
        "habr" -> "habr_agent"
        "linkedin" -> "linkedin_agent"
        else -> key
    }
}

object AgentDirectory {
    const val RUSSIA = "Россия"
    const val ABROAD = "Зарубежье"
    val groups = linkedMapOf(
        RUSSIA to listOf(Sites.G_RU, Sites.G_RU_CO),
        ABROAD to listOf(Sites.G_UAE, Sites.G_EU, Sites.G_AMERICAS, Sites.G_WORLD),
    )

    val agents = listOf(
        AgentEntry("hh", "hh.ru", Sites.G_RU, "https://hh.ru/account/login"),
        AgentEntry("habr", "Хабр Карьера", Sites.G_RU, "https://career.habr.com/"),
        AgentEntry("ods_tg", "ODS Jobs · контакты HR", Sites.G_RU, "https://ods.ai/jobs",
            "Открывает вакансии на ods.ai, показывает контакты и пишет каждому HR один раз в Telegram или Яндекс Почте."),
        AgentEntry("linkedin", "LinkedIn", Sites.G_WORLD, "https://www.linkedin.com/login",
            "Easy Apply по всему миру. Регион задаётся в настройках LinkedIn. Автоматизация может привести к ограничению аккаунта."),
    ) + Sites.all.map { AgentEntry(it.key, it.name, it.group, it.loginUrl, it.note, it.verified) }

    fun entries(folder: String) = agents.filter { it.group == folder || it.group in groups[folder].orEmpty() }
}
