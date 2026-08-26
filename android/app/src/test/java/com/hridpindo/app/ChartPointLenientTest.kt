package com.hridpindo.app

import com.hridpindo.app.data.ChartSpec
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A chart point's x arrives as a string or a number (2026-08-20).
 *
 * The agent labels a trend's x with a date string but a two-numeric-axis chart
 * with a bare number. `ChartPoint.x` was typed `String`, so a numeric x threw —
 * and because a reply's charts are decoded together, one such point cost the
 * message EVERY chart it arrived with. These pin both forms down.
 */
class ChartPointLenientTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun a_date_label_still_decodes() {
        val spec = json.decodeFromString<ChartSpec>(
            """{"type":"line","title":"HR","series":[{"name":"hr","points":[{"x":"2026-08-20","y":72}]}]}""",
        )
        assertEquals("2026-08-20", spec.series[0].points[0].x)
        assertEquals(72.0, spec.series[0].points[0].y, 0.0)
    }

    @Test
    fun a_numeric_x_decodes_instead_of_throwing() {
        val spec = json.decodeFromString<ChartSpec>(
            """{"type":"scatter","title":"Poincare","series":[{"name":"beats","points":[{"x":812,"y":824}]}]}""",
        )
        assertEquals("812", spec.series[0].points[0].x)
        assertEquals(824.0, spec.series[0].points[0].y, 0.0)
    }

    @Test
    fun a_fractional_numeric_x_keeps_its_value() {
        val spec = json.decodeFromString<ChartSpec>(
            """{"type":"scatter","title":"t","series":[{"name":"s","points":[{"x":812.5,"y":9}]}]}""",
        )
        assertEquals("812.5", spec.series[0].points[0].x)
    }

    @Test
    fun one_numeric_point_does_not_destroy_the_whole_reply() {
        // The actual regression: a mixed payload used to throw on the second
        // series and the reader lost the first chart too.
        val spec = json.decodeFromString<List<ChartSpec>>(
            """[{"type":"line","title":"a","series":[{"name":"s","points":[{"x":"2026-08-01","y":1}]}]},
                {"type":"scatter","title":"b","series":[{"name":"s","points":[{"x":700,"y":710}]}]}]""",
        )
        assertEquals(2, spec.size)
        assertEquals("2026-08-01", spec[0].series[0].points[0].x)
        assertEquals("700", spec[1].series[0].points[0].x)
    }
}
