package au.com.shiftyjelly.pocketcasts.compose.toolbars.textselection

import au.com.shiftyjelly.pocketcasts.localization.R as LR

enum class CustomMenuItemOption(val id: Int) {
    Share(1),
    Bookmark(2),
    SaveWord(3),
    SaveQuote(4),
    ;

    val titleResource: Int
        get() = when (this) {
            Share -> LR.string.share
            Bookmark -> LR.string.bookmark
            SaveWord -> LR.string.learning_save_word
            SaveQuote -> LR.string.learning_save_quote
        }
    val order = id
}
