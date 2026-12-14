package app.watify.data.account

import app.watify.core.ApiResult
import app.watify.core.network.createApi
import app.watify.core.network.createOkHttpClient
import app.watify.fakes.ContentFixtures
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** SE14 w docs/mobile-spec.md — `User.isAdmin` z `UserMe.is_admin` (pełny stos jak SE1–SE13). */
class DefaultAccountRepositoryAdminTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun repo(scope: CoroutineScope, persisted: String? = null): DefaultAccountRepository {
        val store = FakeSessionStore(persisted = persisted, loaded = false)
        val api = createApi(server.url("/").toString(), createOkHttpClient(store))
        return DefaultAccountRepository(api.auth, store, scope)
    }

    private fun user(isAdmin: Boolean) =
        User(id = Fixtures.USER_ID, email = "jan@example.com", displayName = "Jan K", isAdmin = isAdmin)

    @Test
    fun `SE14 restore z is_admin true daje isAdmin true`() = runTest {
        val repo = repo(backgroundScope, persisted = "tok")
        server.enqueue(Fixtures.json(200, ContentFixtures.userMe(isAdmin = true)))

        repo.restore()
        advanceUntilIdle()

        assertEquals(SessionState.LoggedIn(user(isAdmin = true)), repo.session.value)
    }

    @Test
    fun `SE14 restore z is_admin false daje isAdmin false`() = runTest {
        val repo = repo(backgroundScope, persisted = "tok")
        server.enqueue(Fixtures.json(200, ContentFixtures.userMe(isAdmin = false)))

        repo.restore()
        advanceUntilIdle()

        assertEquals(SessionState.LoggedIn(user(isAdmin = false)), repo.session.value)
    }

    @Test
    fun `SE14 login z is_admin true daje isAdmin true w wyniku i sesji`() = runTest {
        val repo = repo(backgroundScope)
        repo.restore()
        server.enqueue(Fixtures.json(200, Fixtures.authOut("t1", ContentFixtures.userMe(isAdmin = true))))

        val result = repo.login("jan@example.com", "haslo1234")
        advanceUntilIdle()

        assertEquals(ApiResult.Success(user(isAdmin = true)), result)
        assertEquals(SessionState.LoggedIn(user(isAdmin = true)), repo.session.value)
    }

    @Test
    fun `SE14 login z is_admin false daje isAdmin false w wyniku i sesji`() = runTest {
        val repo = repo(backgroundScope)
        repo.restore()
        server.enqueue(Fixtures.json(200, Fixtures.authOut("t1", ContentFixtures.userMe(isAdmin = false))))

        val result = repo.login("jan@example.com", "haslo1234")
        advanceUntilIdle()

        assertEquals(ApiResult.Success(user(isAdmin = false)), result)
        assertEquals(SessionState.LoggedIn(user(isAdmin = false)), repo.session.value)
    }

    @Test
    fun `SE14 register z is_admin true daje isAdmin true w wyniku i sesji`() = runTest {
        val repo = repo(backgroundScope)
        repo.restore()
        server.enqueue(Fixtures.json(201, Fixtures.authOut("t2", ContentFixtures.userMe(isAdmin = true))))

        val result = repo.register("jan@example.com", "haslo1234", "Jan K")
        advanceUntilIdle()

        assertEquals(ApiResult.Success(user(isAdmin = true)), result)
        assertEquals(SessionState.LoggedIn(user(isAdmin = true)), repo.session.value)
    }

    @Test
    fun `SE14 register z is_admin false daje isAdmin false w wyniku i sesji`() = runTest {
        val repo = repo(backgroundScope)
        repo.restore()
        server.enqueue(Fixtures.json(201, Fixtures.authOut("t2", ContentFixtures.userMe(isAdmin = false))))

        val result = repo.register("jan@example.com", "haslo1234", "Jan K")
        advanceUntilIdle()

        assertEquals(ApiResult.Success(user(isAdmin = false)), result)
        assertEquals(SessionState.LoggedIn(user(isAdmin = false)), repo.session.value)
    }
}
