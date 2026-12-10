package app.tether.ui

import android.content.Context
import java.util.Locale

/**
 * The original's language settings, kept so its screens build: REGISTER's own choice ([UiPrefs], Persian or English in
 * capitals) is the only one, so both always agree.
 */
object Language {
    val TAGS = listOf(UiPrefs.FA, UiPrefs.EN)

    fun get(ctx: Context): String = UiPrefs.lang(ctx)

    fun set(ctx: Context, tag: String) {
        if (tag.isEmpty() || tag == get(ctx)) return
        if (ctx is android.app.Activity) UiPrefs.setLang(ctx, tag)
        else { ctx.getSharedPreferences("register_ui", Context.MODE_PRIVATE).edit().putString("lang", tag).commit(); UiPrefs.init(ctx) }
    }

    fun wrap(base: Context): Context = UiPrefs.wrap(base)

    /** A language's name in that language (English, فارسی). */
    fun nativeName(tag: String): String = Locale.forLanguageTag(tag).let { it.getDisplayLanguage(it) }
        .replaceFirstChar { c -> c.titlecase(Locale.forLanguageTag(tag)) }
}
