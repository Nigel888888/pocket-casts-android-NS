package au.com.shiftyjelly.pocketcasts.settings.onboarding

import android.app.Activity
import android.content.Intent

interface OnboardingLauncher {
    fun launchIntent(onboardingFlow: OnboardingFlow): Intent

    fun openOnboardingFlow(onboardingFlow: OnboardingFlow)

    companion object {
        fun launchIntent(activity: Activity, onboardingFlow: OnboardingFlow): Intent {
            require(activity is OnboardingLauncher) {
                "Unable to launch onboarding flow because the activity is not an ${OnboardingLauncher::class.simpleName}"
            }
            return activity.launchIntent(onboardingFlow)
        }

        fun openOnboardingFlow(activity: Activity, onboardingFlow: OnboardingFlow) {
            // NSReader fork: suppress every paid-upgrade flow. Login and device approval still work.
            if (onboardingFlow.isPaidUpgrade) return
            require(activity is OnboardingLauncher) {
                "Unable to launch onboarding flow because the activity is not an ${OnboardingLauncher::class.simpleName}"
            }
            activity.openOnboardingFlow(onboardingFlow)
        }

        private val OnboardingFlow.isPaidUpgrade: Boolean
            get() = this is OnboardingFlow.Upsell ||
                this is OnboardingFlow.UpsellSuggestedFolder ||
                this is OnboardingFlow.PlusAccountUpgrade ||
                this is OnboardingFlow.PlusAccountUpgradeNeedsLogin ||
                this is OnboardingFlow.PatronAccountUpgrade ||
                this is OnboardingFlow.AccountUpgrade ||
                this is OnboardingFlow.AccountEncouragement ||
                this is OnboardingFlow.Welcome
    }
}
