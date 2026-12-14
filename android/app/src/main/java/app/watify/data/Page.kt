package app.watify.data

/** One page of a list read by cursor; [next] is null on the last page (L1). */
data class Page<out T>(val items: List<T>, val next: String? = null)

inline fun <T, R> Page<T>.mapItems(transform: (T) -> R): Page<R> = Page(items.map(transform), next)
