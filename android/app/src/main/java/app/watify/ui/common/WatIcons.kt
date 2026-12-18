package app.watify.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Icons as 24 by 24 SVG paths, so the app does not need `material-icons-extended`. `Icon` gives them
 * their colour.
 */
object WatIcons {
    // Menu: an outline of 2 with round ends, as in web/src/components/icons.tsx.
    val Home = stroke("Home", "m4 11 8-7 8 7v8a1 1 0 0 1-1 1h-4.5v-6h-5v6H5a1 1 0 0 1-1-1z")
    val Search = stroke("Search", "M17.5 11a6.5 6.5 0 1 1-13 0 6.5 6.5 0 0 1 13 0zM16 16l4.5 4.5")
    val Browse = stroke("Browse", "M4 4h6.5v6.5H4zM13.5 4H20v6.5h-6.5zM4 13.5h6.5V20H4zM13.5 13.5H20V20h-6.5z")
    val History = stroke("History", "M4 12a8 8 0 1 0 2.35-5.65L4 8.7M4 4.5v4.2h4.2M12 8v4.2l2.8 1.8")
    val Settings = stroke("Settings", "M4 7h9m5 0h2M4 17h2m5 0h9M15.5 4.5v5M8.5 14.5v5")
    val Upload = stroke("Upload", "M12 16V4m0 0-4.5 4.5M12 4l4.5 4.5M4 15v3a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-3")
    val Playlists = stroke("Playlists", "M4 6h12M4 12h12M4 18h7m6.5-3.5V20m0 0a1.75 1.75 0 1 1-1.75-1.75H17.5z")
    val NewPlaylist = stroke("NewPlaylist", "M12 5v14M5 12h14")
    val Queue = stroke("Queue", "M4 6h16M4 12h10M4 18h10m3-3.5v5l4-2.5z")

    // Account, in the same style.
    val Login = stroke("Login", "M15 4h3a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-3M10 16l4-4-4-4M14 12H4")
    val Register = stroke("Register", "M15 20a6 6 0 0 0-12 0M9 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM19 8v6M16 11h6")
    val Logout = stroke("Logout", "M9 20H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h3M16 16l4-4-4-4M20 12H10")

    // Player: filled.
    val Play = fill("Play", "M8 5.5v13a1 1 0 0 0 1.5.86l10.4-6.5a1 1 0 0 0 0-1.72L9.5 4.64A1 1 0 0 0 8 5.5z")
    val Pause = fill(
        "Pause",
        "M7.2 5h2.1a1.2 1.2 0 0 1 1.2 1.2v11.6a1.2 1.2 0 0 1-1.2 1.2H7.2A1.2 1.2 0 0 1 6 17.8V6.2A1.2 1.2 0 0 1 7.2 5z " +
            "M14.7 5h2.1a1.2 1.2 0 0 1 1.2 1.2v11.6a1.2 1.2 0 0 1-1.2 1.2h-2.1a1.2 1.2 0 0 1-1.2-1.2V6.2a1.2 1.2 0 0 1 1.2-1.2z",
    )
    val Prev = fill(
        "Prev",
        "M6 5h.5a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z " +
            "M19 6.2v11.6a1 1 0 0 1-1.55.83l-8.4-5.8a1 1 0 0 1 0-1.66l8.4-5.8A1 1 0 0 1 19 6.2z",
    )
    val Next = fill(
        "Next",
        "M17.5 5h.5a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1h-.5a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z " +
            "M5 6.2v11.6a1 1 0 0 0 1.55.83l8.4-5.8a1 1 0 0 0 0-1.66l-8.4-5.8A1 1 0 0 0 5 6.2z",
    )
    val QueueAdd = stroke("QueueAdd", "M4 6h16M4 12h9M4 18h9M18 13v8m-4-4h8")
    val Check = stroke("Check", "m5 12.5 4.5 4.5L19 7.5")

    // Who may open it (D-087).
    val Lock = stroke("Lock", "M6 10.5h12v9H6zM8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5")
    val Link = stroke(
        "Link",
        "M10 14a4 4 0 0 0 5.66 0l3-3a4 4 0 0 0-5.66-5.66l-1 1M14 10a4 4 0 0 0-5.66 0l-3 3a4 4 0 0 0 5.66 5.66l1-1",
    )

    // Entries of the ⋮ menus.
    val Edit = stroke("Edit", "M4 20l1-4.5L16 4.5 19.5 8 8.5 19zM13.5 7l3.5 3.5")
    val Remove = stroke("Remove", "M4.5 7h15M9.5 7V4.5h5V7M6.5 7l1 13h9l1-13M10 11v5M14 11v5")
    val Report = stroke("Report", "M5.5 21V4M5.5 4.5h12.5l-2.5 4.25L18 13H5.5")
    val Music = stroke(
        "Music",
        "M9 18V6l10-2v12M9 18a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0zM19 16a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0z",
    )

    /** The handle of a row that can be dragged; only Android has one. */
    val Grip = stroke("Grip", "M9 6h.01M15 6h.01M9 12h.01M15 12h.01M9 18h.01M15 18h.01")

    // The uploader, from the player's menu (as on the web).
    val Follow = stroke(
        "Follow",
        "M13.5 8a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0zM3.5 19.5c0-3.3 2.9-5.5 6.5-5.5s6.5 2.2 6.5 5.5M19 8v6M16 11h6",
    )
    val Following = stroke(
        "Following",
        "M13.5 8a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0zM3.5 19.5c0-3.3 2.9-5.5 6.5-5.5s6.5 2.2 6.5 5.5M16 11l2 2 4-4.5",
    )
    val Block = stroke("Block", "M20.5 12a8.5 8.5 0 1 1-17 0 8.5 8.5 0 0 1 17 0zM6 6l12 12")

    // Likes and comments.
    val Heart = stroke(
        "Heart",
        "M12 20.5s-7.5-4.6-9.3-9.2C1.4 8 3.5 4.5 7 4.5c2 0 3.5 1.1 5 3 1.5-1.9 3-3 5-3 3.5 0 5.6 3.5 4.3 6.8-1.8 4.6-9.3 9.2-9.3 9.2z",
    )
    val HeartFilled = fill(
        "HeartFilled",
        "M12 20.5s-7.5-4.6-9.3-9.2C1.4 8 3.5 4.5 7 4.5c2 0 3.5 1.1 5 3 1.5-1.9 3-3 5-3 3.5 0 5.6 3.5 4.3 6.8-1.8 4.6-9.3 9.2-9.3 9.2z",
    )
    val Comment = stroke("Comment", "M21 12a8 8 0 0 1-11.6 7.1L4 20.5l1.4-4.6A8 8 0 1 1 21 12z")
}

private fun builder(name: String) = ImageVector.Builder(
    name = "WatIcons.$name",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
)

private fun stroke(name: String, d: String): ImageVector = builder(name)
    .addPath(
        pathData = addPathNodes(d),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )
    .build()

private fun fill(name: String, d: String): ImageVector = builder(name)
    .addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black))
    .build()
