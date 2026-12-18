package com.xiaobei206.hongguotvnext.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedTest {
    @Test
    fun removesDuplicateIdsAndStopsWhenTheNextPageAddsNothing() = runTest {
        val first = Card(id = "series-1", title = "A")
        var calls = 0
        val feed = Feed(this) { cursor ->
            calls++
            if (cursor.isEmpty()) {
                FeedPage(listOf(first, first), cursor = "page-2", more = true)
            } else {
                FeedPage(listOf(first), cursor = "page-3", more = true)
            }
        }

        feed.loadMore()
        runCurrent()
        assertEquals(1, calls)
        assertEquals(listOf("series-1"), feed.cards.map { it.id })
        assertTrue(feed.more)

        feed.loadMore()
        runCurrent()
        assertEquals(2, calls)
        assertEquals(1, feed.cards.size)
        assertFalse("A page without new card IDs must stop automatic pagination", feed.more)
    }

    @Test
    fun cancelledInitialLoadCanBeRetriedWhenFeedIsStillEmpty() = runTest {
        var calls = 0
        val blocked = CompletableDeferred<FeedPage>()
        val expected = Card(id = "after-cancel", title = "Recovered")
        val feed = Feed(this) {
            calls++
            if (calls == 1) blocked.await() else FeedPage(listOf(expected), more = false)
        }

        feed.loadMore()
        runCurrent()
        assertTrue(feed.started)
        assertTrue(feed.loading)

        feed.cancelPending()
        runCurrent()
        assertFalse(feed.started)
        assertFalse(feed.loading)
        assertTrue(feed.cards.isEmpty())

        feed.loadMore()
        runCurrent()
        assertEquals(2, calls)
        assertEquals(listOf(expected.id), feed.cards.map { it.id })
        assertTrue(feed.started)
    }

    @Test
    fun staticFeedDoesNotRequestMorePages() = runTest {
        val feed = Feed.of(this, listOf(Card(id = "cached", title = "Cached")))
        feed.loadMore()
        runCurrent()

        assertEquals(1, feed.cards.size)
        assertFalse(feed.more)
        assertFalse(feed.loading)
    }

@Test
    fun refreshStartsAnUninitializedEmptyFeed() = runTest {
        val feed = Feed(this) { FeedPage(listOf(Card(id = "refreshed", title = "Refreshed")), more = false) }
        feed.refresh(merging = false)
        assertTrue(feed.started)
        assertFalse(feed.wantsMore)
    }

    @Test
    fun cancelledOldLoadCannotClearTheNewLoadsLoadingState() = runTest {
        var calls = 0
        val oldStarted = CompletableDeferred<Unit>()
        val releaseOldFinally = CompletableDeferred<Unit>()
        val newStarted = CompletableDeferred<Unit>()
        val releaseNewFetch = CompletableDeferred<Unit>()
        val feed = Feed(this) {
            calls++
            if (calls == 1) {
                oldStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { releaseOldFinally.await() }
                }
            } else {
                newStarted.complete(Unit)
                releaseNewFetch.await()
                FeedPage(listOf(Card(id = "new", title = "New")), more = false)
            }
        }

        feed.loadMore()
        runCurrent()
        oldStarted.await()
        feed.cancelPending()
        feed.loadMore()
        runCurrent()
        newStarted.await()
        assertTrue(feed.loading)
        releaseOldFinally.complete(Unit)
        runCurrent()
        assertTrue("The old cancelled Job must not clear the new load state", feed.loading)
        releaseNewFetch.complete(Unit)
        runCurrent()
        assertFalse(feed.loading)
        assertEquals(listOf("new"), feed.cards.map { it.id })
    }
}
