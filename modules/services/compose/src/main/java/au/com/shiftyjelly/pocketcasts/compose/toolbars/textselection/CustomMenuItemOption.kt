package au.com.shiftyjelly.pocketcasts.compose.toolbars.textselection

import au.com.shiftyjelly.pocketcasts.localization.R as LR

enum class CustomMenuItemOption(val id: Int) {
    Share(1),
    Bookmark(2),
    SaveWord(3),
    SaveQuote(4),
    Lookup(5),
    AiExplain(6),
    ;

    val titleResource: Int
        get() = when (this) {
            Share -> LR.string.share
            Bookmark -> LR.string.bookmark
            SaveWord -> LR.string.learning_save_word
            SaveQuote -> LR.string.learning_save_quote
            Lookup -> LR.string.lookup_menu_lookup
            AiExplain -> LR.string.lookup_menu_ai_explain
        }
    val order = id
}
