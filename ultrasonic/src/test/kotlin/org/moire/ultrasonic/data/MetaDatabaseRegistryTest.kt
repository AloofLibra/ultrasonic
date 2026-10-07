package org.moire.ultrasonic.data

import org.amshove.kluent.shouldBeEqualTo
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify

class MetaDatabaseRegistryTest {
    @Test
    fun `server switch reuses handles and deletion closes only its server`() {
        val first: MetaDatabase = mock()
        val second: MetaDatabase = mock()
        val opened = mutableListOf<Int>()
        val deleted = mutableListOf<Int>()
        val registry = MetaDatabaseRegistry(
            open = { id ->
                opened += id
                if (id == 1) first else second
            },
            deleteFile = { deleted += it }
        )

        registry.forServer(1) shouldBeEqualTo first
        registry.forServer(2) shouldBeEqualTo second
        registry.forServer(1) shouldBeEqualTo first
        opened shouldBeEqualTo listOf(1, 2)

        registry.delete(1)

        verify(first).close()
        deleted shouldBeEqualTo listOf(1)
        registry.forServer(2) shouldBeEqualTo second
        opened shouldBeEqualTo listOf(1, 2)
    }
}
