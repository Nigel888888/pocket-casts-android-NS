package au.com.shiftyjelly.pocketcasts.models.type

import au.com.shiftyjelly.pocketcasts.payment.SubscriptionTier
import com.automattic.eventhorizon.UserType
import java.time.Instant

sealed interface SignInState {
    val isSignedIn: Boolean

    val isSignedInAsFree: Boolean

    val isSignedOut: Boolean
        get() = !isSignedIn

    // NSReader fork: no Plus upsell entry points anywhere in the app.
    val isNoAccountOrFree: Boolean
        get() = false

    val isSignedInAsPlus: Boolean

    val isSignedInAsPatron: Boolean

    // NSReader fork: treated as Plus so no upgrade prompts or Plus badges are shown.
    val isSignedInAsPlusOrPatron: Boolean
        get() = true

    val isSignedInAsPaid: Boolean

    val isExpiredTrial: Boolean

    val analyticsValue: UserType

    data class SignedIn(
        val email: String,
        val subscription: Subscription?,
    ) : SignInState {
        override val isSignedIn
            get() = true

        // NSReader fork: never report as free, so no upgrade prompts are shown.
        override val isSignedInAsFree
            get() = false

        override val isSignedInAsPlus
            get() = subscription?.tier == SubscriptionTier.Plus

        override val isSignedInAsPatron: Boolean
            get() = subscription?.tier == SubscriptionTier.Patron

        override val isSignedInAsPaid: Boolean
            get() = subscription?.platform?.isPaid == true

        override val isExpiredTrial: Boolean
            get() = subscription?.platform == SubscriptionPlatform.Gift && subscription.expiryDate < Instant.now()

        override val analyticsValue: UserType
            get() = if (subscription == null) {
                UserType.Free
            } else {
                UserType.Paid
            }
    }

    data object SignedOut : SignInState {
        override val isSignedIn
            get() = false

        override val isSignedInAsFree
            get() = false

        override val isSignedInAsPlus
            get() = false

        override val isSignedInAsPatron: Boolean
            get() = false

        override val isSignedInAsPaid: Boolean
            get() = false

        override val isExpiredTrial: Boolean
            get() = false

        override val analyticsValue: UserType
            get() = UserType.Unsigned
    }
}
