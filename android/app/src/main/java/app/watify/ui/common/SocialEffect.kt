package app.watify.ui.common

/** Efekty sekcji społecznościowych (ocena, polubienie, komentarze). */
sealed interface SocialEffect {
    /** Gość próbował ocenić, polubić albo skomentować — ekran kieruje do LoginRoute(Back). */
    data object RequireLogin : SocialEffect
}
