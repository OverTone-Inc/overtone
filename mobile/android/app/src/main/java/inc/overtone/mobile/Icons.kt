package inc.overtone.mobile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

private const val HEART =
    "M12 20.7C11 20.7 2 14.2 2 8.6C2 5.3 4.4 3.3 7.3 3.3C9.4 3.3 11 4.4 12 6.1" +
        "C13 4.4 14.6 3.3 16.7 3.3C19.6 3.3 22 5.3 22 8.6C22 14.2 13 20.7 12 20.7Z"
private const val RING = "M12 2.4A9.6 9.6 0 1 1 12 21.6A9.6 9.6 0 1 1 12 2.4Z"
private const val REPEAT =
    "M3 11V10Q3 6 7 6H20M17 3L20 6L17 9M21 13V14Q21 18 17 18H4M7 15L4 18L7 21"

// Original 24-unit vectors. Parse each silhouette on first use and share it across rows.
enum class G(private val fill: String = "", private val line: String = "", weight: Float = 1.9f) {
    Home(fill = "M1.6 10L10.3 2.6Q12 1.2 13.7 2.6L22.4 10C23.4 10.9 23 12.3 21.6 12.3H20.4V19.6" +
        "Q20.4 21.7 18.3 21.7H15.9Q14.6 21.7 14.6 20.4V15Q14.6 13.8 13.4 13.8H10.6Q9.4 13.8 9.4 15" +
        "V20.4Q9.4 21.7 8.1 21.7H5.7Q3.6 21.7 3.6 19.6V12.3H2.4C1 12.3 0.6 10.9 1.6 10Z"),
    Search(line = "M10 3A7 7 0 1 1 10 17A7 7 0 1 1 10 3ZM15.2 15.2L21 21", weight = 2.9f),
    Library(fill = "M2 4Q2 2.5 3.5 2.5H5Q6.5 2.5 6.5 4V20Q6.5 21.5 5 21.5H3.5Q2 21.5 2 20Z" +
        "M8.2 4Q8.2 2.5 9.7 2.5H11.2Q12.7 2.5 12.7 4V20Q12.7 21.5 11.2 21.5H9.7Q8.2 21.5 8.2 20Z" +
        "M14.4 5Q14 3.5 15.5 3.1L16.9 2.7Q18.4 2.3 18.8 3.8L22.9 19Q23.3 20.5 21.8 20.9" +
        "L20.4 21.3Q18.9 21.7 18.5 20.2Z"),
    Person(fill = "M12 2C18 2 17.8 11.7 12 11.7S6 2 12 2ZM12 13.3C17.9 13.3 21 16.8 21 19.6" +
        "Q21 21.5 18.8 21.5H5.2Q3 21.5 3 19.6C3 16.8 6.1 13.3 12 13.3Z"),
    Gear(line = "M8.9 4.6Q9.8 4.3 9.9 3.8L10.1 2.5Q10.2 2 10.9 1.9H13.1Q13.8 2 13.9 2.5L14.1 3.8Q14.2 4.3 15.1 4.6" +
        "Q15.9 5 16.4 4.7L17.4 4Q17.9 3.6 18.4 4.1L19.9 5.6Q20.4 6.1 20 6.6L19.3 7.6Q19 8.1 19.4 8.9" +
        "Q19.7 9.8 20.2 9.9L21.5 10.1Q22 10.2 22.1 10.9V13.1Q22 13.8 21.5 13.9L20.2 14.1Q19.7 14.2 19.4 15.1" +
        "Q19 15.9 19.3 16.4L20 17.4Q20.4 17.9 19.9 18.4L18.4 19.9Q17.9 20.4 17.4 20L16.4 19.3Q15.9 19 15.1 19.4" +
        "Q14.2 19.7 14.1 20.2L13.9 21.5Q13.8 22 13.1 22.1H10.9Q10.2 22 10.1 21.5L9.9 20.2Q9.8 19.7 8.9 19.4" +
        "Q8.1 19 7.6 19.3L6.6 20Q6.1 20.4 5.6 19.9L4.1 18.4Q3.6 17.9 4 17.4L4.7 16.4Q5 15.9 4.6 15.1" +
        "Q4.3 14.2 3.8 14.1L2.5 13.9Q2 13.8 1.9 13.1V10.9Q2 10.2 2.5 10.1L3.8 9.9Q4.3 9.8 4.6 8.9" +
        "Q5 8.1 4.7 7.6L4 6.6Q3.6 6.1 4.1 5.6L5.6 4.1Q6.1 3.6 6.6 4L7.6 4.7Q8.1 5 8.9 4.6Z" +
        "M12 8.4A3.6 3.6 0 1 1 12 15.6A3.6 3.6 0 1 1 12 8.4Z", weight = 1.7f),
    Back(line = "M15.5 4L7.5 12L15.5 20", weight = 2.5f),
    Down(line = "M4 8.5L12 16.5L20 8.5", weight = 2.5f),
    Right(line = "M8.5 4L16.5 12L8.5 20", weight = 2.5f),
    X(line = "M5.5 5.5L18.5 18.5M18.5 5.5L5.5 18.5", weight = 2.3f),
    Plus(line = "M12 4V20M4 12H20", weight = 2.3f),

    Play(fill = "M5 4.2Q5 1 7.8 2.7L21 10.5Q23.5 12 21 13.5L7.8 21.3Q5 23 5 19.8Z"),
    Pause(fill = "M4.6 4.1Q4.6 2.6 6.1 2.6H8.5Q10 2.6 10 4.1V19.9Q10 21.4 8.5 21.4H6.1Q4.6 21.4 4.6 19.9Z" +
        "M14 4.1Q14 2.6 15.5 2.6H17.9Q19.4 2.6 19.4 4.1V19.9Q19.4 21.4 17.9 21.4H15.5Q14 21.4 14 19.9Z"),
    Prev(fill = "M12.1 10.7V6Q12.1 4.1 10.4 5.2L1.7 10.8Q-0.1 12 1.7 13.2L10.4 18.8Q12.1 19.9 12.1 18V13.3" +
        "L20.8 18.8Q22.5 19.9 22.5 18V6Q22.5 4.1 20.8 5.2Z"),
    Next(fill = "M11.9 10.7V6Q11.9 4.1 13.6 5.2L22.3 10.8Q24.1 12 22.3 13.2L13.6 18.8Q11.9 19.9 11.9 18V13.3" +
        "L3.2 18.8Q1.5 19.9 1.5 18V6Q1.5 4.1 3.2 5.2Z"),
    Heart(line = HEART),
    Liked(fill = HEART),
    More(fill = "M3 12A2 2 0 1 1 7 12A2 2 0 1 1 3 12ZM10 12A2 2 0 1 1 14 12A2 2 0 1 1 10 12Z" +
        "M17 12A2 2 0 1 1 21 12A2 2 0 1 1 17 12Z"),
    Lyrics(line = "M7 3.5H17Q21.5 3.5 21.5 8V13Q21.5 17.5 17 17.5H11L6 21.2V17.5Q2.5 17 2.5 13V8Q2.5 3.5 7 3.5Z" +
        "M7.5 8.5H16.5M7.5 12.5H13"),
    Queue(fill = "M2.1 4.7Q2.1 3.5 3.3 4.2L7.4 6.5Q8.4 7.1 7.4 7.7L3.3 10Q2.1 10.7 2.1 9.5Z",
        line = "M11.2 7.1H21M3 13H21M3 19H21", weight = 2.1f),
    Volume(fill = "M3.3 8.5H6L10.5 4.6Q12.2 3.2 12.2 5.4V18.6Q12.2 20.8 10.5 19.4L6 15.5H3.3Q1.7 15.5 1.7 13.9" +
        "V10.1Q1.7 8.5 3.3 8.5Z", line = "M15.6 8.7Q18.3 12 15.6 15.3M18.8 5.9Q24.3 12 18.8 18.1"),
    Quiet(fill = "M7.6 8.5H10.3L14.8 4.6Q16.5 3.2 16.5 5.4V18.6Q16.5 20.8 14.8 19.4L10.3 15.5H7.6" +
        "Q6 15.5 6 13.9V10.1Q6 8.5 7.6 8.5Z"),
    Shuffle(line = "M2.5 18H4C10 18 12 6 17.7 6H21M18 3L21 6L18 9M2.5 6H4Q6.7 6 9 9" +
        "M14.5 15Q16.3 18 18.3 18H21M18 15L21 18L18 21", weight = 2.1f),
    Repeat(line = REPEAT, weight = 2.1f),
    One(line = REPEAT + "M10.4 10.2L12.5 8.9V15"),
    Timer(line = "M12 5A8.5 8.5 0 1 1 12 22A8.5 8.5 0 1 1 12 5ZM10 2H14M12 2V5M18.5 7.9L20.5 5.9M12 13.5L15.6 9.9"),
    Equalizer(line = "M4 8V16M8 3V21M12 7V17M16 5V19M20 9V15", weight = 2.3f),
    Add(line = RING + "M12 7.5V16.5M7.5 12H16.5"),
    Trash(line = "M3.5 6H20.5M9 6V4Q9 2.5 10.5 2.5H13.5Q15 2.5 15 4V6" +
        "M5.2 6L6.1 19Q6.3 21.5 8.7 21.5H15.3Q17.7 21.5 17.9 19L18.8 6M10 10V17.5M14 10V17.5"),
    Playlist(fill = "M17.9 15.8C22 15.8 21.8 21.7 16.9 21.7S12.7 15.8 17.9 15.8Z",
        line = "M3 5H20M3 11H11M3 17H9M19.6 18V10.6L22.1 10"),
    Songs(fill = "M6.6 16C11.3 16 10.3 22 5.5 22S1.4 16 6.6 16Z" +
        "M17.2 13.5C21.9 13.5 20.9 19.5 16.1 19.5S12 13.5 17.2 13.5Z",
        line = "M8.4 18.4V5.4L19.1 2.8V15.9M8.4 9.1L19.1 6.5", weight = 2.1f),
    Albums(line = "M6 4H18Q21 4 21 7V18Q21 21 18 21H6Q3 21 3 18V7Q3 4 6 4Z" +
        "M12 7.9A4.6 4.6 0 1 1 12 17.1A4.6 4.6 0 1 1 12 7.9Z",
        fill = "M11 12.5A1 1 0 1 1 13 12.5A1 1 0 1 1 11 12.5Z"),
    Artist(line = "M15.9 2.4A5.7 5.7 0 1 1 15.9 13.8A5.7 5.7 0 1 1 15.9 2.4Z" +
        "M10.5 9.9L2.6 19.1L4.9 21.4L14.1 13.5M12 4.2L19.8 12"),
    Folder(line = "M2 7Q2 4 5 4H8Q9.2 4 9.9 4.8L11.8 7H19Q22 7 22 10V17Q22 20 19 20H5Q2 20 2 17ZM2 10.5H22"),
    Scan(line = "M3 8V6Q3 3 6 3H8M16 3H18Q21 3 21 6V8M21 16V18Q21 21 18 21H16M8 21H6Q3 21 3 18V16M3 12H21"),
    Arrow(line = "M4 12H20M13 5L20 12L13 19", weight = 2.2f),
    Check(line = "M3.5 12.4L9.4 18.4L20.5 5.6", weight = 2.4f),

    Theme(line = "M11.5 2.4C6.5 2.4 2.3 6.7 2.3 12C2.3 17.1 6.2 21.6 11.4 21.6Q14 21.6 13.4 19.2" +
        "C12.8 16.8 13.6 15.5 16.2 15.5C20.3 15.5 21.7 13.6 21.7 10.8C21.7 6.1 16.7 2.4 11.5 2.4Z",
        fill = "M6.3 11A1.5 1.5 0 1 1 6.3 14A1.5 1.5 0 1 1 6.3 11ZM9.1 6.4A1.5 1.5 0 1 1 9.1 9.4A1.5 1.5 0 1 1 9.1 6.4Z" +
        "M14.4 5.7A1.5 1.5 0 1 1 14.4 8.7A1.5 1.5 0 1 1 14.4 5.7ZM17.6 9.6A1.5 1.5 0 1 1 17.6 12.6A1.5 1.5 0 1 1 17.6 9.6Z"),
    Bell(line = "M12 3.5Q18.4 3.5 18.4 11C18.4 14.8 21 15.6 21 17Q21 18 19.5 18H4.5Q3 18 3 17" +
        "C3 15.6 5.6 14.8 5.6 11Q5.6 3.5 12 3.5ZM12 3V2M10 21Q12 22.7 14 21"),
    Storage(line = "M2.2 13.8L5.5 5.6Q6.1 4 7.7 4H16.3Q17.9 4 18.5 5.6L21.8 13.8" +
        "M5 12.5H19Q22 12.5 22 15.5V17Q22 20 19 20H5Q2 20 2 17V15.5Q2 12.5 5 12.5ZM6 16.2H9M17.9 16.2H18.1"),
    Lock(line = "M7 10V7.5Q7 2 12 2Q17 2 17 7.5V10M7 10H17Q20 10 20 13V18Q20 21 17 21H7Q4 21 4 18V13Q4 10 7 10ZM12 14V17"),
    Info(line = RING + "M10.8 11.2H12V16.8H13.4", fill = "M12 6.2A1.3 1.3 0 1 1 12 8.8A1.3 1.3 0 1 1 12 6.2Z"),
    Plugins(line = "M4 3H8Q9 3 9 4V8Q9 9 8 9H4Q3 9 3 8V4Q3 3 4 3ZM16 3H20Q21 3 21 4V8Q21 9 20 9H16Q15 9 15 8V4Q15 3 16 3Z" +
        "M4 15H8Q9 15 9 16V20Q9 21 8 21H4Q3 21 3 20V16Q3 15 4 15ZM15 18H21M18 15V21"),
    Stats(line = "M4 20V13M12 20V4M20 20V9", weight = 3.7f),
    Headphones(line = "M2.6 16.5V12C2.6 -0.5 21.4 -0.5 21.4 12V16.5M2.6 16Q2.6 13 5 13H6.1Q7.6 13 7.6 14.5" +
        "V19.6Q7.6 21.1 6.1 21.1H5.4Q2.6 21.1 2.6 18ZM21.4 16Q21.4 13 19 13H17.9Q16.4 13 16.4 14.5V19.6" +
        "Q16.4 21.1 17.9 21.1H18.6Q21.4 21.1 21.4 18Z"),
    Text(line = "M2 19L7.1 5H8L13.1 19M3.9 14.3H11.3M16 10.1Q17 9.1 18.8 9.1Q22 9.1 22 12.6V19" +
        "M22 13.4C13.1 12.7 14.1 19 17.9 19C20.8 19 22 17.5 22 15.5"),
    Export(line = "M8 9H6Q4 9 4 11V19Q4 21 6 21H18Q20 21 20 19V11Q20 9 18 9H16M12 14V2M8 6L12 2L16 6"),
    Import(line = "M4 14V18Q4 20.5 6.5 20.5H17.5Q20 20.5 20 18V14M12 3V15M7.5 10.5L12 15L16.5 10.5"),
    Moon(line = "M10.1 2.7C5.7 3.6 2.5 7.4 2.5 12C2.5 17.2 6.8 21.5 12 21.5C16.6 21.5 20.4 18.3 21.3 13.9" +
        "C13.7 16.1 7.9 10.3 10.1 2.7Z"),
    Globe(line = RING + "M12 2.4C6.3 6 6.3 18 12 21.6C17.7 18 17.7 6 12 2.4ZM2.5 12H21.5", weight = 1.7f),
    Maximize(line = "M3.5 10V3.5H10M3.5 3.5L10 10M14 20.5H20.5V14M20.5 20.5L14 14"),
    Minimize(line = "M10 3.5V10H3.5M3.5 3.5L10 10M20.5 14H14V20.5M20.5 20.5L14 14"),
    Wave(line = "M1.5 12H4C5.5 12 5.5 7.6 7 7.6S8.5 17.5 10 17.5S11.4 4 13 4S14.5 16.4 16 16.4" +
        "S17.5 9.4 19 9.4S20 12 22.5 12"),
    Bluetooth(line = "M5.5 6.5L17.6 16.6L11.4 21.8V2.2L17.6 7.4L5.5 17.5"),
    Brand(fill = "M2.1 10.1A10.1 10.1 0 0 1 21.9 10.1H18.8A7.1 7.1 0 0 0 5.2 10.1Z" +
        "M2.1 13.9A10.1 10.1 0 0 0 21.9 13.9H18.8A7.1 7.1 0 0 1 5.2 13.9Z",
        line = "M1.2 12H4.8C6.3 12 6.1 9.7 7.3 9.7S8.6 14.7 9.8 14.7S10.8 7 12 7S13.1 17 14.3 17" +
        "S15.4 9.7 16.6 9.7S17.8 12 19.2 12H22.8", weight = 1.45f),
    History(line = "M2.5 4V9H7.5M2.8 9C4.1 5.1 7.4 2.5 12 2.5A9.5 9.5 0 1 1 3.1 15M12 6.8V12L15.6 14.4");

    private val solid by lazy { fill.vectorPath() }
    private val contour by lazy { line.vectorPath() }
    private val pen = Stroke(width = weight, cap = StrokeCap.Round, join = StrokeJoin.Round)

    internal fun draw(scope: DrawScope, color: Color) {
        solid?.let { scope.drawPath(it, color) }
        contour?.let { scope.drawPath(it, color, style = pen) }
    }
}

private fun String.vectorPath(): Path? =
    if (isEmpty()) null else PathParser().parsePathString(this).toPath()

/** The enclosing control owns its localized accessible name and its touch target. */
@Composable
fun Glyph(
    icon: G,
    size: Int = 24,
    color: Color = LocalContentColor.current,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.size(size.dp)) {
        val width = this.size.width
        val height = this.size.height
        val side = minOf(width, height)
        withTransform({
            translate((width - side) / 2f, (height - side) / 2f)
            scale(side / 24f, side / 24f, pivot = Offset.Zero)
        }) {
            icon.draw(this, color)
        }
    }
}
