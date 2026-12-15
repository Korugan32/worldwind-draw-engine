package com.tcsappdev.worldwinddraw.serialization

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
class KmzTest {
    @Test
    fun readsEveryKindOfKmz() {
        listOf(MANY to 40, ONE to 1, STORED to 1).forEach { (file, shapes) ->
            val bytes = Base64.decode(file)
            assertTrue(Kmz.isKmz(bytes))
            assertEquals(shapes, Kmz.decode(bytes).entities.size)
        }
    }

    @Test
    fun kmlTextIsNotKmz() {
        assertFalse(Kmz.isKmz("<kml/>".encodeToByteArray()))
    }

    @Test
    fun brokenFileIsRefused() {
        val file = Base64.decode(MANY)
        assertNull(Kmz.kml(file.copyOf(file.size / 2)))
        file.fill(0x55, 100, 300)
        assertFailsWith<DrawFormatException> { Kmz.decode(file) }
    }

    // Made with Python's zipfile: dynamic codes, fixed codes, and stored (not compressed); the last one's KML is in a folder.
    private companion object {
        const val MANY = "UEsDBBQAAAAIABR/hF2BWEOYBwAAAAUAAAAPAAAAZmlsZXMvcmVzaW0udHh0K0otzswFAFBLAwQUAAAACAAUf4RdSwJ9VgICAAB7EAAABwAAAGRvYy5rbWyl2M1u2lAQhu" +
        "FbQV639pmZ81sZZ1N1WWXRXoBFrQQR7Aic0Muv0zlSs6j6VRo2CHHgFYvvkXF/9/P8tHudLtfjMu8bal2zm+bD8uM4P+yb79++fMzN3dCftkPbwfm6bx7X9flT191ut3Z5" +
        "nuaH47Wdp7XbTnTccjP0n5fDy3ma16G/fxoP03m8nIZ+Hs/T8HU5rePO9d3vV/39cnw7dViWy5Yb1+k6cGnd9vjgnT5vZ9+/3Xf1M927r/57hUCFpFaSpcKgwlEr5C0VAR" +
        "UpWmGyVDyoBK6VbKkEUIlBKxIslQgqKWvFs6WSQKVQrRRLJf+7Qs5rJURLpYAKJa1EMa0SjH9bpWaSbfxg/eTr+pNp/QTmT6HOP5vmT2D/FOv+i2n/BACgXAEoJgAICEBF" +
        "BSBnEoAAAeyUACITAQQMYKaaMRlAAAEWRYDYhAABBdirAiQmBRgosP0IzXiTAgwU4CQ1Y7sGAApwVgUomBRgoAAXVYCiSQEGCghxzZgUYKCAcFUgmRRgoIBIVSCbFGCggI" +
        "SqQDYpwEABiVWBYlKAgQKSVAF2JgUEKLBd1WqGTAoIUMA7qRmTAgIU8KQKMNv+CgAFPKsCLCYFBCjgPdeMSQEBCvigCrA3KSBAAR9VAQ4mBQQo4DPVjEkBAQr4ogpwNCkg" +
        "QIHgqgLpPxXo/twYeLtbMPwCUEsBAhQDFAAAAAgAFH+EXYFYQ5gHAAAABQAAAA8AAAAAAAAAAAAAAIABAAAAAGZpbGVzL3Jlc2ltLnR4dFBLAQIUAxQAAAAIABR/hF1LAn" +
        "1WAgIAAHsQAAAHAAAAAAAAAAAAAACAATQAAABkb2Mua21sUEsFBgAAAAACAAIAcgAAAFsCAAAAAA=="
        const val ONE = "UEsDBBQAAAAIABR/hF2BWEOYBwAAAAUAAAAPAAAAZmlsZXMvcmVzaW0udHh0K0otzswFAFBLAwQUAAAACAAUf4Rd58OPlZkAAADTAAAABwAAAGRvYy5rbWxNjrEOwjAMRH" +
        "+lygxJqBgAuemCGFEH+IAoWCVqY1dNoHw+KSDRWyzrnn0H9Sv0xRPH6JkqsZFaFEiOb57aSlwvp/VO1Aa6DGWQYiXuKQ0HpaZpkjwgtT5KwqQyoUpZCgNHdo+AlAw0vXUY" +
        "7NgZIBvQnLlLttCgPhs07GfKMY85ziaMptxLnbXa6u/M7NIG9btRi9fqHzi3MG9QSwECFAMUAAAACAAUf4RdgVhDmAcAAAAFAAAADwAAAAAAAAAAAAAAgAEAAAAAZmlsZX" +
        "MvcmVzaW0udHh0UEsBAhQDFAAAAAgAFH+EXefDj5WZAAAA0wAAAAcAAAAAAAAAAAAAAIABNAAAAGRvYy5rbWxQSwUGAAAAAAIAAgByAAAA8gAAAAAA"
        const val STORED = "UEsDBBQAAAAAABR/hF2BWEOYBQAAAAUAAAAPAAAAZmlsZXMvcmVzaW0udHh0cmVzaW1QSwMEFAAAAAAAFH+EXefDj5XTAAAA0wAAAAwAAABrbGFzb3IvYS5rbWw8P3htbC" +
        "B2ZXJzaW9uPSIxLjAiIGVuY29kaW5nPSJVVEYtOCI/PjxrbWwgeG1sbnM9Imh0dHA6Ly93d3cub3Blbmdpcy5uZXQva21sLzIuMiI+PERvY3VtZW50PjxQbGFjZW1hcms+" +
        "PG5hbWU+Tm9rdGEgMDwvbmFtZT48UG9pbnQ+PGNvb3JkaW5hdGVzPjI5LjAwMDAsNDAuMDAwMCwwPC9jb29yZGluYXRlcz48L1BvaW50PjwvUGxhY2VtYXJrPjwvRG9jdW" +
        "1lbnQ+PC9rbWw+UEsBAhQDFAAAAAAAFH+EXYFYQ5gFAAAABQAAAA8AAAAAAAAAAAAAAIABAAAAAGZpbGVzL3Jlc2ltLnR4dFBLAQIUAxQAAAAAABR/hF3nw4+V0wAAANMA" +
        "AAAMAAAAAAAAAAAAAACAATIAAABrbGFzb3IvYS5rbWxQSwUGAAAAAAIAAgB3AAAALwEAAAAA"
    }
}
