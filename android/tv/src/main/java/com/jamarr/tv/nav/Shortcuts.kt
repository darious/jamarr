package com.jamarr.tv.nav

/**
 * The screens other apps can open with a `jamarr://` link (Orbit's remote shortcuts; the catalogue entry
 * `android/external/jamarr.json` in darious/scripts lists the same uris). [Search] also starts typing: the search
 * box is focused with the keyboard up, so the phone remote's typing reaches it.
 */
enum class Shortcut(val host: String, val section: Section, val typing: Boolean = false) {
    Artists("artists", Section.Artists),
    Playlists("playlists", Section.Playlists),
    History("history", Section.History),
    Search("search", Section.Search, typing = true),
    ;

    companion object {
        const val SCHEME = "jamarr"

        /** The shortcut a link opens, or null for anything else (other schemes, `jamarr://track/…`, unknown hosts). */
        fun fromUri(uri: String?): Shortcut? {
            val rest = uri?.trim()?.takeIf { it.startsWith("$SCHEME://", ignoreCase = true) }
                ?.substring(SCHEME.length + 3) ?: return null
            val host = rest.takeWhile { it != '/' && it != '?' && it != '#' }.lowercase()
            val path = rest.drop(host.length).takeWhile { it != '?' && it != '#' }.trim('/')
            if (path.isNotEmpty()) return null
            return entries.firstOrNull { it.host == host }
        }
    }
}
