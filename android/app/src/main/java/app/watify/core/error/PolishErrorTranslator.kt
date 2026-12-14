package app.watify.core.error

import app.watify.core.ApiFailure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Polskie komunikaty błędów API — sekcja ER w docs/mobile-spec.md.
 *
 * Kolejność: (1) `detail` tekstowy → stałe i wzorce (niezależnie od statusu); (2) 422 z niepustą
 * listą `detail` → reguły walidacji; (3) tekst zależny od statusu. Nigdy nie rzuca.
 */
class PolishErrorTranslator : ErrorTranslator {

    override fun translate(failure: ApiFailure): String = when (failure) {
        is ApiFailure.Http -> translateHttp(failure.status, failure.body)
        ApiFailure.Network -> NETWORK
        is ApiFailure.Unexpected -> GENERIC
    }

    private fun translateHttp(status: Int, body: String?): String {
        val detail = parseDetail(body)
        if (detail is JsonPrimitive && detail.isString) {
            translateDetailText(detail.content)?.let { return it }
        }
        if (status == 422 && detail is JsonArray && detail.isNotEmpty()) {
            return detail.map(::validationLine).distinct().joinToString("\n")
        }
        return byStatus(status)
    }

    /** Pole `detail` z treści JSON; null, gdy treść pusta, nie-JSON lub bez `detail`. */
    private fun parseDetail(body: String?): JsonElement? {
        if (body.isNullOrBlank()) return null
        val root = try {
            Json.parseToJsonElement(body)
        } catch (_: Exception) {
            return null
        }
        return (root as? JsonObject)?.get("detail")
    }

    private fun translateDetailText(detail: String): String? {
        CONSTANTS[detail]?.let { return it }
        MAX_SIZE.matchEntire(detail)?.let { return "Plik jest za duży. Limit to ${it.groupValues[1]} MB." }
        SUPPORTED_FORMATS.matchEntire(detail)?.let {
            return "Nieobsługiwany format pliku. Dozwolone: ${it.groupValues[1]}."
        }
        if (detail.startsWith("Too many login attempts")) {
            return "Zbyt wiele prób logowania. Spróbuj ponownie za kilka minut."
        }
        return null
    }

    /** Jedna linia dla elementu `detail` błędu 422. */
    private fun validationLine(item: JsonElement): String {
        val obj = item as? JsonObject ?: return INVALID_DATA
        val field = (obj["loc"] as? JsonArray)
            ?.filterIsInstance<JsonPrimitive>()
            ?.lastOrNull { it.isString }
            ?.content
            ?: return INVALID_DATA
        val label = FIELD_LABELS[field] ?: return INVALID_DATA
        return "$label: ${validationDescription(field, obj)}"
    }

    private fun validationDescription(field: String, obj: JsonObject): String {
        val type = (obj["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val ctx = obj["ctx"] as? JsonObject
        return when (type) {
            "missing" -> "pole jest wymagane"
            "string_too_short" -> {
                val n = ctx.intField("min_length")
                when {
                    n == 1 -> "pole nie może być puste"
                    n != null && n > 1 -> "musi mieć co najmniej $n ${chars(n)}"
                    else -> INVALID_VALUE
                }
            }
            "string_too_long" -> {
                val n = ctx.intField("max_length")
                if (n != null && n >= 0) "może mieć najwyżej $n ${chars(n)}" else INVALID_VALUE
            }
            "value_error" -> if (field == "email") "nieprawidłowy adres e-mail" else INVALID_VALUE
            "multiple_of" -> ctx.numberField("multiple_of")?.let { "musi być wielokrotnością $it" } ?: INVALID_VALUE
            "greater_than_equal" -> ctx.numberField("ge")?.let { "musi wynosić co najmniej $it" } ?: INVALID_VALUE
            "less_than_equal" -> ctx.numberField("le")?.let { "może wynosić najwyżej $it" } ?: INVALID_VALUE
            "float_type" -> "musi być liczbą"
            else -> INVALID_VALUE
        }
    }

    /** Liczba całkowita z `ctx` (nie tekst); null, gdy brak lub inny typ. */
    private fun JsonObject?.intField(name: String): Int? =
        (this?.get(name) as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    /**
     * Liczba z `ctx` zapisana po polsku jak ocena: bez zbędnych zer, przecinek dziesiętny
     * (`0.5` → `0,5`, `5.0` → `5`); null, gdy brak, tekst albo nie-liczba.
     */
    private fun JsonObject?.numberField(name: String): String? {
        val primitive = (this?.get(name) as? JsonPrimitive)?.takeIf { !it.isString } ?: return null
        val number = primitive.content.toBigDecimalOrNull() ?: return null
        if (number.signum() == 0) return "0"
        return number.stripTrailingZeros().toPlainString().replace('.', ',')
    }

    private fun byStatus(status: Int): String = when {
        status == 401 -> "Zaloguj się, aby kontynuować."
        status == 403 -> "Nie masz uprawnień do tej operacji."
        status == 404 -> "Nie znaleziono."
        status == 413 -> "Plik jest za duży."
        status == 415 -> "Nieobsługiwany format pliku."
        status == 422 -> INVALID_DATA
        status == 429 -> "Zbyt wiele żądań. Spróbuj ponownie za chwilę."
        status >= 500 -> "Serwer jest chwilowo niedostępny. Spróbuj ponownie później."
        else -> GENERIC
    }

    private companion object {
        const val GENERIC = "Coś poszło nie tak. Spróbuj ponownie."
        const val NETWORK = "Brak połączenia z serwerem. Sprawdź połączenie z internetem."
        const val INVALID_DATA = "Nieprawidłowe dane."
        const val INVALID_VALUE = "nieprawidłowa wartość"

        val CONSTANTS = mapOf(
            "Not authenticated" to "Zaloguj się, aby kontynuować.",
            "Session expired or invalid" to "Sesja wygasła. Zaloguj się ponownie.",
            "Invalid email or password" to "Nieprawidłowy e-mail lub hasło.",
            "Email already taken" to "Konto z tym adresem e-mail już istnieje.",
            "Display name already taken" to "Ta nazwa wyświetlana jest już zajęta.",
            "Recording not found" to "Nie ma takiego nagrania.",
            "File is not a valid audio recording" to "Plik nie jest prawidłowym nagraniem audio.",
            "Comment not found" to "Nie ma takiego komentarza.",
            "You can only delete your own comments" to "Możesz usuwać tylko własne komentarze.",
            // Etap 5 (ER46–ER48).
            "User not found" to "Nie ma takiego użytkownika.",
            "You can only edit your own recordings" to "Możesz edytować tylko własne nagrania.",
            "You can only delete your own recordings" to "Możesz usuwać tylko własne nagrania.",
            // Playlisty (ER54–ER60); ER60 inny niż w webie — aplikacja sama pobiera playlistę od nowa.
            "Playlist not found" to "Nie znaleziono playlisty.",
            "You can only edit your own playlists" to "Możesz zmieniać tylko własne playlisty.",
            "You can only delete your own playlists" to "Możesz usuwać tylko własne playlisty.",
            "Playlist item not found" to "Tego nagrania nie ma już w playliście.",
            "Recording already in playlist" to "To nagranie jest już w playliście.",
            "Playlist is full" to "Playlista jest pełna — limit to 200 nagrań.",
            "Order must list every playlist item exactly once" to
                "Playlista zmieniła się w międzyczasie — spróbuj ponownie.",
        )

        val MAX_SIZE = Regex("""^Maximum file size is (\d+) MB$""")
        val SUPPORTED_FORMATS = Regex("""^Supported formats: (.+)$""")

        val FIELD_LABELS = mapOf(
            "email" to "E-mail",
            "password" to "Hasło",
            "display_name" to "Nazwa wyświetlana",
            "title" to "Tytuł",
            "file" to "Plik",
            "value" to "Ocena",
            "content" to "Komentarz",
            // Etap 5 (ER49–ER51); `user_id` celowo bez etykiety → „Nieprawidłowe dane.” (ER52).
            "q" to "Fraza",
            "visibility" to "Widoczność",
            // Playlisty (ER61–ER64); `item_ids`, `recording_id`, `contains`, `playlist_id`, `item_id`
            // celowo bez etykiety → „Nieprawidłowe dane.”.
            "name" to "Nazwa playlisty",
            "description" to "Opis",
        )

        /** Odmiana: 1 → znak; 2–4 (poza 12–14) → znaki; pozostałe → znaków. */
        fun chars(n: Int): String = when {
            n == 1 -> "znak"
            n % 10 in 2..4 && n % 100 !in 12..14 -> "znaki"
            else -> "znaków"
        }
    }
}
