package app.watify

import android.app.Application
import kotlinx.coroutines.launch

class WatifyApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Odtworzenie sesji z zapisanego tokenu (GET /auth/me).
        container.appScope.launch { container.accountRepository.restore() }
    }
}
