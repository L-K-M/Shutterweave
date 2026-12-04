package org.shutterweave.core

import java.io.IOException
import kotlin.test.*
class PublishTransactionTest {
    @Test fun publishOnlyAfterWriteAndRollbackOnFailure() {
        val events=mutableListOf<String>()
        fun operation(fail: Boolean)=object: PublishTransaction.Operations<Int> {
            override fun create(): Int { events += "create"; return 7 }
            override fun write(item: Int) { events += "write"; if(fail) throw IOException("disk full") }
            override fun publish(item: Int) { events += "publish" }
            override fun rollback(item: Int) { events += "delete" }
        }
        assertFailsWith<IOException> { PublishTransaction.run(operation(true)) }
        assertEquals(listOf("create","write","delete"),events)
        events.clear(); assertEquals(7,PublishTransaction.run(operation(false)))
        assertEquals(listOf("create","write","publish"),events)
    }
}
