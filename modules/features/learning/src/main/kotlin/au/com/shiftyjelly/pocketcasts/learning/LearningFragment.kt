package au.com.shiftyjelly.pocketcasts.learning

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import au.com.shiftyjelly.pocketcasts.compose.AppTheme
import au.com.shiftyjelly.pocketcasts.compose.extensions.contentWithoutConsumedInsets
import au.com.shiftyjelly.pocketcasts.learning.ui.LearningScreen
import au.com.shiftyjelly.pocketcasts.views.fragments.BaseFragment
import dagger.hilt.android.AndroidEntryPoint

/**
 * Entry point for the local learning tools (vocabulary + quote collection).
 * Opened from the player shelf and the profile menu.
 */
@AndroidEntryPoint
class LearningFragment : BaseFragment() {

    companion object {
        fun newInstance(): LearningFragment = LearningFragment()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ) = contentWithoutConsumedInsets {
        AppTheme(themeType = theme.activeTheme) {
            LearningScreen(viewModel = hiltViewModel<LearningViewModel>())
        }
    }
}
