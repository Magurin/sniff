package app.sniff.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PriceChartTest {

    @Test fun rangeChangeIsSignedAndRounded() {
        assertEquals("−25%", rangeChange(2.0, 1.5))
        assertEquals("+4.21%", rangeChange(100.0, 104.21))
        assertEquals("+12.3%", rangeChange(1.0, 1.123))
        assertEquals("0%", rangeChange(0.5, 0.5))
        // Sub-cent prices keep their precision: the change is relative.
        assertEquals("−50%", rangeChange(0.00002, 0.00001))
    }

    @Test fun rangeChangeNeedsAPositiveStart() {
        assertNull(rangeChange(0.0, 1.0))
        assertNull(rangeChange(-1.0, 1.0))
        assertNull(rangeChange(Double.NaN, 1.0))
        assertNull(rangeChange(1.0, Double.POSITIVE_INFINITY))
    }
}
