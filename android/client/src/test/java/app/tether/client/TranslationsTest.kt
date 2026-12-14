package app.tether.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Best-effort translations (Turkish, #39): a missing string is fine, it shows in English, but a string that is there
 * must take the same placeholders as the English one (a wrong one crashes String.format), and there must be no key
 * English does not have. App names are never translated.
 */
class TranslationsTest {
    private val res = File("src/main/res")
    private val placeholder = Regex("""%%|%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[sdfxc]""")

    private fun strings(dir: String): Map<String, String> =
        Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(File(res, "$dir/strings.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }

    /** Android 13's per-app language (#51) offers exactly the languages the app has strings for. */
    @Test fun localeConfigListsEveryLanguage() {
        val listed = Regex("""<locale android:name="([^"]+)"""").findAll(File(res, "xml/locales_config.xml").readText())
            .map { it.groupValues[1] }.toSet()
        val translated = res.listFiles()!!.filter { it.name.startsWith("values-") && File(it, "strings.xml").exists() }
            .map { it.name.removePrefix("values-") }.toSet()
        assertEquals(translated + "en", listed)
        assertTrue("the manifest points at it", File("src/main/AndroidManifest.xml").readText().contains("""android:localeConfig="@xml/locales_config""""))
    }

    @Test fun turkishMatchesEnglish() {
        val en = strings("values")
        val tr = strings("values-tr")
        assertTrue("values-tr has no strings", tr.isNotEmpty())
        assertEquals("keys English does not have", emptySet<String>(), tr.keys - en.keys)
        assertTrue("app names stay untranslated", "app_name" !in tr && "dialer_label" !in tr)
        for ((key, text) in tr) {
            assertEquals("placeholders of $key", placeholder.findAll(en.getValue(key)).map { it.value }.sorted().toList(),
                placeholder.findAll(text).map { it.value }.sorted().toList())
        }
    }
}
