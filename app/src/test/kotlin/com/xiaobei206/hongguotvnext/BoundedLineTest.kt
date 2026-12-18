package com.xiaobei206.hongguotvnext

import com.xiaobei206.hongguotvnext.cast.BoundedLineTooLongException
import com.xiaobei206.hongguotvnext.cast.readBoundedUtf8Line
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BoundedLineTest {
    @Test
    fun readsUtf8AndStopsAtLineEnding() {
        val bytes = "电视接力\r\nignored".toByteArray(Charsets.UTF_8)
        assertEquals("电视接力", readBoundedUtf8Line(ByteArrayInputStream(bytes), 64))
    }

    @Test
    fun emptyEofReturnsNull() {
        assertNull(readBoundedUtf8Line(ByteArrayInputStream(byteArrayOf()), 8))
    }

    @Test
    fun rejectsLineLongerThanByteBudget() {
        try {
            readBoundedUtf8Line(ByteArrayInputStream("123456789\n".toByteArray()), 8)
            throw AssertionError("Expected BoundedLineTooLongException")
        } catch (_: BoundedLineTooLongException) {
            // Expected.
        }
    }

    @Test
    fun countsCarriageReturnsAgainstByteBudget() {
        val bytes = ByteArray(9) { 13 }
        try {
            readBoundedUtf8Line(ByteArrayInputStream(bytes), 8)
            throw AssertionError("Expected BoundedLineTooLongException for CR-only input")
        } catch (_: BoundedLineTooLongException) {
            // Raw CR bytes count against the budget.
        }
    }
}
