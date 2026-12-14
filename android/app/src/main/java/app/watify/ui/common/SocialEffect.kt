package app.watify.ui.common

/** What an action of a guest leads to. */
sealed interface SocialEffect {
    data object RequireLogin : SocialEffect
}
