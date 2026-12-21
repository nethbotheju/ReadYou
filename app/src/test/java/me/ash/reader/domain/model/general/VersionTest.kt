package me.ash.reader.domain.model.general

import org.junit.Assert.assertEquals
import org.junit.Test

class VersionTest {

    @Test
    fun `parses nightly version suffix as its base version`() {
        assertEquals("0.16.2", Version("0.16.2-nightly.42").toString())
        assertEquals(
            Version("0.16.2").compareTo(Version("0.16.2-nightly.42")),
            0,
        )
    }
}
