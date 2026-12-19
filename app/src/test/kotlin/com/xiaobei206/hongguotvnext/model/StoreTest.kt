package com.xiaobei206.hongguotvnext.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class HistoryPersistenceTest {
    @Test
    fun historyCanDeferProgressWritesUntilPersistNow() {
        val root = Files.createTempDirectory("hongguotv-history-test").toFile()
        try {
            val history = History(root)
            history.record(
                Watch(
                    seriesID = "series-1",
                    title = "测试短剧",
                    episode = 3,
                    position = 12.5,
                    duration = 90.0,
                    total = 8,
                ),
                persist = false,
            )
            history.flush()
            assertFalse("a deferred heartbeat must not write history.json", File(root, "history.json").exists())
            assertEquals(12.5, history.get("series-1")?.position ?: -1.0, 0.001)

            history.record(
                Watch(
                    seriesID = "series-1",
                    title = "测试短剧",
                    episode = 3,
                    position = 37.25,
                    duration = 90.0,
                    total = 8,
                ),
                persist = false,
            )
            history.persistNow()
            history.flush()

            val restored = History(root).get("series-1")
            assertNotNull("persistNow must write the latest dirty snapshot", restored)
            assertEquals(37.25, restored!!.position, 0.001)
            assertEquals(3, restored.episode)
        } finally {
            root.deleteRecursively()
        }
    }
}
