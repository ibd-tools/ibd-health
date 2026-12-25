package io.github.ibd_tools.ibdhealth

import java.util.Locale

/** In-app language choice; [tag] is null when the app follows the system language. */
enum class AppLanguage(val tag: String?) {
    SYSTEM(null), GERMAN("de"), ENGLISH("en");

    companion object {
        private val SUPPORTED = setOf("de", "en")

        private fun language(tag: String): String = Locale.forLanguageTag(tag).language

        /** Choice from the app locales as comma-separated language tags; empty means system. */
        fun fromTags(tags: String): AppLanguage {
            val first = tags.substringBefore(',').trim()
            if (first.isEmpty()) return SYSTEM
            return entries.firstOrNull { it.tag == language(first) } ?: SYSTEM
        }

        /**
         * Language the UI is shown in. Like Android's resource resolution, a later system language
         * that is supported wins over the English default.
         */
        fun effective(choice: AppLanguage, systemTags: List<String>): String =
            choice.tag ?: systemTags.map(::language).firstOrNull { it in SUPPORTED } ?: "en"

        /** Tag of the primary system language if the app follows it but does not support it, else null. */
        fun unsupportedSystemTag(choice: AppLanguage, systemTags: List<String>): String? =
            if (choice != SYSTEM) null
            else systemTags.firstOrNull()?.takeIf { language(it).isNotEmpty() && language(it) !in SUPPORTED }

        /** Name of the language of [tag] in that language itself, capitalized. */
        fun ownName(tag: String): String {
            val l = Locale.forLanguageTag(tag)
            return l.getDisplayLanguage(l).replaceFirstChar { it.titlecase(l) }
        }
    }
}
