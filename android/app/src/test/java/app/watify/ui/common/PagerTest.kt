package app.watify.ui.common

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.Responses
import app.watify.ui.testing.fail
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Rules L1 to L3. */
class PagerTest {
    @get:Rule
    val main = MainDispatcherRule()

    private data class Row(val id: String, val text: String = id)

    private val cursors = mutableListOf<String?>()
    private val responses = Responses<ApiResult<Page<Row>>>()
    private val changes = mutableListOf<PagedState<Row>>()
    private val failures = mutableListOf<ApiFailure>()

    private fun pager() = Pager<Row>(
        scope = CoroutineScope(main.dispatcher),
        translator = FakeErrorTranslator(),
        key = { it.id },
        onChange = { changes += it },
        onFailure = { failures += it },
        fetch = { cursor ->
            cursors += cursor
            responses.next()
        },
    )

    private fun page(vararg ids: String, next: String? = null) = Page(ids.map { Row(it) }, next)
    private val Pager<Row>.ids get() = state.value.items.map { it.id }

    @Test
    fun `the first page is read without a cursor`() = runTest {
        val gate = responses.enqueueGate()
        val pager = pager()
        pager.start()
        assertTrue(pager.state.value.isLoading)
        gate.complete(ApiResult.Success(page("a", "b", next = "c1")))
        assertEquals(listOf<String?>(null), cursors)
        assertEquals(listOf("a", "b"), pager.ids)
        assertFalse(pager.state.value.isLoading)
        assertFalse(pager.state.value.endReached)
    }

    @Test
    fun `a page without a next cursor is the last one`() = runTest {
        responses.succeed(page("a"))
        val pager = pager()
        pager.start()
        assertTrue(pager.state.value.endReached)
        pager.loadMore()
        assertEquals(1, cursors.size)
    }

    @Test
    fun `an empty page with a next cursor is not the end`() = runTest {
        responses.succeed(page("a", next = "c1"))
        responses.succeed(page(next = "c2"))
        responses.succeed(page("b"))
        val pager = pager()
        pager.start()
        pager.loadMore()
        assertFalse(pager.state.value.endReached)
        pager.loadMore()
        assertEquals(listOf(null, "c1", "c2"), cursors)
        assertEquals(listOf("a", "b"), pager.ids)
    }

    @Test
    fun `the next page adds only items that are not in the list yet`() = runTest {
        responses.succeed(page("a", "b", next = "c1"))
        responses.succeed(page("b", "c"))
        val pager = pager()
        pager.start()
        pager.loadMore()
        assertEquals(listOf(null, "c1"), cursors)
        assertEquals(listOf("a", "b", "c"), pager.ids)
    }

    @Test
    fun `one page loads at a time`() = runTest {
        val first = responses.enqueueGate()
        val pager = pager()
        pager.start()
        pager.loadMore()
        assertEquals(1, cursors.size)
        first.complete(ApiResult.Success(page("a", next = "c1")))
        pager.loadMore()
        pager.loadMore()
        assertEquals(listOf(null, "c1"), cursors)
        assertTrue(pager.state.value.isLoadingMore)
    }

    @Test
    fun `a failed first page gives an error and can be tried again`() = runTest {
        responses.fail()
        responses.succeed(page("a"))
        val pager = pager()
        pager.start()
        assertEquals(t(ApiFailure.Network), pager.state.value.error)
        assertFalse(pager.state.value.isLoading)
        assertEquals(listOf<ApiFailure>(ApiFailure.Network), failures)
        pager.retry()
        assertEquals(listOf("a"), pager.ids)
        assertNull(pager.state.value.error)
    }

    @Test
    fun `a failed next page keeps the list`() = runTest {
        responses.succeed(page("a", next = "c1"))
        responses.fail()
        val pager = pager()
        pager.start()
        pager.loadMore()
        val state = pager.state.value
        assertEquals(listOf("a"), pager.ids)
        assertEquals(t(ApiFailure.Network), state.loadMoreError)
        assertFalse(state.isLoadingMore)
        assertFalse(state.endReached)
    }

    @Test
    fun `a refresh replaces the list only when its answer comes`() = runTest {
        responses.succeed(page("a", "b"))
        val gate = responses.enqueueGate()
        val pager = pager()
        pager.start()
        pager.refresh()
        assertEquals(listOf("a", "b"), pager.ids)
        assertTrue(pager.state.value.isRefreshing)
        gate.complete(ApiResult.Success(page("c", next = "n1")))
        assertEquals(listOf("c"), pager.ids)
        assertFalse(pager.state.value.isRefreshing)
        assertFalse(pager.state.value.endReached)
        pager.loadMore()
        assertEquals(listOf(null, null, "n1"), cursors)
    }

    @Test
    fun `a failed refresh keeps the list and its place`() = runTest {
        responses.succeed(page("a", next = "c1"))
        responses.fail()
        responses.succeed(page("b"))
        val pager = pager()
        pager.start()
        pager.refresh()
        assertEquals(listOf("a"), pager.ids)
        assertEquals(t(ApiFailure.Network), pager.state.value.error)
        assertFalse(pager.state.value.isRefreshing)
        pager.loadMore()
        assertEquals(listOf(null, null, "c1"), cursors)
        assertEquals(listOf("a", "b"), pager.ids)
    }

    @Test
    fun `a next page asked for before a refresh is dropped`() = runTest {
        responses.succeed(page("a", next = "c1"))
        val old = responses.enqueueGate()
        responses.succeed(page("x", next = "x1"))
        val pager = pager()
        pager.start()
        pager.loadMore()
        pager.refresh()
        old.complete(ApiResult.Success(page("b")))
        assertEquals(listOf("x"), pager.ids)
        assertFalse(pager.state.value.endReached)
        assertFalse(pager.state.value.isLoadingMore)
    }

    @Test
    fun `an old answer that comes during the refresh is dropped too`() = runTest {
        responses.succeed(page("a", next = "c1"))
        val old = responses.enqueueGate()
        val fresh = responses.enqueueGate()
        val pager = pager()
        pager.start()
        pager.loadMore()
        pager.refresh()
        old.complete(ApiResult.Success(page("b")))
        assertEquals(listOf("a"), pager.ids)
        fresh.complete(ApiResult.Success(page("x")))
        assertEquals(listOf("x"), pager.ids)
    }

    @Test
    fun `reset forgets the list and the answers on their way`() = runTest {
        responses.succeed(page("a", next = "c1"))
        val old = responses.enqueueGate()
        val pager = pager()
        pager.start()
        pager.loadMore()
        pager.reset()
        old.complete(ApiResult.Success(page("b")))
        assertEquals(emptyList<String>(), pager.ids)
    }

    @Test
    fun `edit changes the loaded items and is reported`() = runTest {
        responses.succeed(page("a", "b", next = "c1"))
        val pager = pager()
        pager.start()
        pager.edit { items -> items.filter { it.id != "a" } }
        assertEquals(listOf("b"), pager.ids)
        assertEquals(pager.state.value, changes.last())
        pager.loadMore()
        assertEquals("c1", cursors.last())
    }

    @Test
    fun `reload drops an answer still on its way and keeps the old rows until the new ones come`() = runTest {
        responses.succeed(page("a", next = "c1"))
        val late = responses.enqueueGate()
        val fresh = responses.enqueueGate()
        val pager = pager()
        pager.start()
        pager.loadMore()
        pager.reload()
        assertEquals(listOf("a"), pager.ids)
        late.complete(ApiResult.Success(page("old")))
        assertEquals(listOf("a"), pager.ids)
        fresh.complete(ApiResult.Success(page("new")))
        assertEquals(listOf("new"), pager.ids)
    }
}
