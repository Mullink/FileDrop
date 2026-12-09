package com.liquorbee.mobile

import android.app.Application
import com.liquorbee.mobile.carts.CartStore
import com.liquorbee.mobile.carts.CatalogRepository
import com.liquorbee.mobile.carts.RestockRepository
import com.liquorbee.mobile.carts.ReorderRepository
import com.liquorbee.mobile.core.network.ApiService
import com.liquorbee.mobile.core.network.NetworkModule
import com.liquorbee.mobile.core.network.TokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Holds the app-wide singletons (network client, token storage) and a single source of truth for
 * "are we logged in right now" that both the nav graph (start destination) and the 401 handler
 * (force sign-out from anywhere) drive. Kept intentionally simple (no DI framework) given the
 * current app size - revisit if/when this grows past Phase 1.
 */
class LiquorBeeApplication : Application() {

    lateinit var tokenStore: TokenStore
        private set

    lateinit var apiService: ApiService
        private set

    // Shared by the Scan and Carts screens so both always see the same carts/catalog.
    val cartStore: CartStore by lazy { CartStore(this) }
    val catalogRepository: CatalogRepository by lazy { CatalogRepository(apiService) }
    val restockRepository: RestockRepository by lazy { RestockRepository(apiService) }
    val reorderRepository: ReorderRepository by lazy { ReorderRepository(this, apiService, catalogRepository) }
    val itemInsightsRepository: com.liquorbee.mobile.carts.ItemInsightsRepository by lazy { com.liquorbee.mobile.carts.ItemInsightsRepository(apiService) }
    /** Whether this store sells wholesale (web's Wholesale Manager switch), plus its saved orders list. */
    val wholesaleAccess: com.liquorbee.mobile.wholesale.WholesaleAccess by lazy { com.liquorbee.mobile.wholesale.WholesaleAccess(this, apiService) }

    private val _isLoggedIn = MutableStateFlow(false)
    val isLoggedIn: StateFlow<Boolean> get() = _isLoggedIn

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /**
     * Whether this session may change items (price, quantity, cost, details, creating items, linking
     * barcodes, pushing inventory counts). False only when the store has a mobile admin PIN and it
     * wasn't entered: the app is then view-only for items. See [TokenStore.adminPinRequired].
     */
    private val _canEditItems = MutableStateFlow(true)
    val canEditItems: StateFlow<Boolean> get() = _canEditItems

    /**
     * Admin mode: the store has an admin PIN and it was entered (Home's profile menu, Admin Login).
     * Stays on until Exit Admin or the store logs out, so one device can be handed between staff
     * without logging the store out.
     */
    private val _adminState = MutableStateFlow(AdminState.NoPin)
    val adminState: StateFlow<AdminState> get() = _adminState

    enum class AdminState { NoPin, Locked, Admin }

    private fun updateItemAccess() {
        val state = when {
            !tokenStore.adminPinRequired -> AdminState.NoPin
            tokenStore.adminUnlocked -> AdminState.Admin
            else -> AdminState.Locked
        }
        _adminState.value = state
        _canEditItems.value = state != AdminState.Locked
    }

    /** Record whether the store has an admin PIN and whether it was entered (store login, Admin Login). */
    fun setAdminAccess(pinRequired: Boolean, unlocked: Boolean) {
        tokenStore.adminPinRequired = pinRequired
        tokenStore.adminUnlocked = unlocked
        updateItemAccess()
    }

    /** Exit Admin: back to view-only, still logged in to the store. */
    fun exitAdmin() {
        tokenStore.adminUnlocked = false
        updateItemAccess()
    }

    /**
     * Re-read whether the store has an admin PIN, so turning it on (or off) applies to sessions that
     * were already logged in. Keeps the last known value when the server can't say (offline, or an
     * older server without the endpoint).
     */
    fun refreshAdminPinRequired() {
        appScope.launch {
            val response = runCatching { apiService.getMobileAdminPinRequired() }.getOrNull() ?: return@launch
            val required = response.body()?.takeIf { response.isSuccessful } ?: return@launch
            tokenStore.adminPinRequired = required
            updateItemAccess()
        }
    }

    // Mirrors the web app's sessionStorage "justLoggedIn" flag (see home-page.ts) - true for
    // exactly one Home screen creation right after a successful login, so the zoom-burst splash
    // plays once per login rather than every time Home is reached (e.g. after a 401 forces you
    // back to it, or the process is merely resumed).
    private var justLoggedIn = false

    override fun onCreate() {
        super.onCreate()
        tokenStore = TokenStore(this)
        apiService = NetworkModule.createApiService(tokenStore) { signOut() }
        _isLoggedIn.value = tokenStore.isLoggedIn
        updateItemAccess()
        if (tokenStore.isLoggedIn) refreshAdminPinRequired()
    }

    fun signIn() {
        justLoggedIn = true
        updateItemAccess()
        _isLoggedIn.value = true
    }

    fun consumeJustLoggedIn(): Boolean {
        val value = justLoggedIn
        justLoggedIn = false
        return value
    }

    fun signOut() {
        tokenStore.clear()
        // Carts belong to the store that was signed in - don't carry them over to the next login.
        cartStore.clearAll()
        catalogRepository.clear()
        restockRepository.reset()
        reorderRepository.reset()
        itemInsightsRepository.reset()
        wholesaleAccess.reset()
        updateItemAccess()
        _isLoggedIn.value = false
    }
}
