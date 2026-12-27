package app.samlist.data.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import app.samlist.util.quietly
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/**
 * Observes validated internet availability so Samlist can show a calm "Offline · saved locally"
 * indicator in store basements and quietly resume sync once connectivity returns.
 */
class ConnectivityMonitor(
    context: Context,
    private val onBackOnline: () -> Unit = {}
) {
    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _isOnline = MutableStateFlow(checkCurrentlyOnline())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    init {
        quietly {
            connectivityManager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    updateOnlineState(checkCurrentlyOnline())
                }

                override fun onLost(network: Network) {
                    _isOnline.value = checkCurrentlyOnline()
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val hasNet = isValidatedInternet(networkCapabilities)
                    updateOnlineState(hasNet)
                }
            })
        }
    }

    private fun updateOnlineState(nowOnline: Boolean) {
        val wasOnline = _isOnline.getAndUpdate { nowOnline }
        if (!wasOnline && nowOnline) {
            onBackOnline()
        }
    }

    private fun checkCurrentlyOnline(): Boolean {
        return runCatching {
            val active = connectivityManager.activeNetwork ?: return false
            val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
            isValidatedInternet(caps)
        }.getOrDefault(true)
    }

    private fun isValidatedInternet(caps: NetworkCapabilities): Boolean {
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
