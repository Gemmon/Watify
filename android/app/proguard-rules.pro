# Kotlin's multifile facades (StringsKt, CollectionsKt, ...) are chains of package-private
# classes: StringsKt__StringBuilderKt extends StringsKt__IndentKt. R8 moved one link out of
# kotlin.text and 1.0.1 crashed at start with IllegalAccessError (android-v1.0.1, 2026-12-18).
# Keeping their names keeps every link in its package; they are still shrunk and optimised.
-keep,allowshrinking,allowoptimization class kotlin.**.*Kt__* { }
