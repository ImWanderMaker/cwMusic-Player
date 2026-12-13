package kr.ai.cw.music.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

/** Current transport kind for quality/download policy (spec 3.1/4.2). */
enum class NetworkKind { WIFI, MOBILE, ROAMING, OTHER, OFFLINE }

/** Roaming streaming policy (spec 3.1: blocked by default). */
enum class RoamingPolicy { BLOCK, USE_MOBILE_QUALITY, USE_WIFI_QUALITY }

/** Download network policy (spec 4.2: Wi-Fi only by default). */
enum class DownloadNetworkPolicy {
    WIFI_ONLY,
    WIFI_OR_MOBILE,
    ANY,
}

object NetworkPolicy {

    fun currentKind(context: Context): NetworkKind {
        val manager = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return NetworkKind.OFFLINE
        val network = manager.activeNetwork ?: return NetworkKind.OFFLINE
        val caps = manager.getNetworkCapabilities(network)
            ?: return NetworkKind.OFFLINE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return NetworkKind.OFFLINE
        }
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                NetworkKind.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                if (caps.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING,
                    )
                ) {
                    NetworkKind.MOBILE
                } else {
                    NetworkKind.ROAMING
                }
            else -> NetworkKind.OTHER
        }
    }

    /**
     * Effective streaming cap in kbps (0 = original), or null when
     * streaming is blocked (roaming block / offline). Downloaded
     * originals never consult this.
     */
    fun effectiveQualityKbps(
        context: Context,
        settings: SettingsStore,
    ): Int? = when (currentKind(context)) {
        // -1 = Auto (spec 3.1): original on Wi-Fi, 192kbps on
        // mobile data.
        NetworkKind.WIFI, NetworkKind.OTHER ->
            settings.wifiQualityKbps.takeIf { it >= 0 } ?: 0
        NetworkKind.MOBILE ->
            settings.mobileQualityKbps.takeIf { it >= 0 } ?: 192
        NetworkKind.ROAMING -> when (settings.roamingPolicy) {
            RoamingPolicy.BLOCK -> null
            RoamingPolicy.USE_MOBILE_QUALITY ->
                settings.mobileQualityKbps.takeIf { it >= 0 } ?: 192
            RoamingPolicy.USE_WIFI_QUALITY ->
                settings.wifiQualityKbps.takeIf { it >= 0 } ?: 0
        }
        NetworkKind.OFFLINE -> null
    }

    /** Whether a download transfer may run right now (spec 4.2). */
    fun downloadAllowed(
        context: Context,
        settings: SettingsStore,
        allowOnce: Boolean,
    ): Boolean {
        if (allowOnce) return currentKind(context) != NetworkKind.OFFLINE
        return when (settings.downloadNetworkPolicy) {
            DownloadNetworkPolicy.WIFI_ONLY ->
                currentKind(context) == NetworkKind.WIFI
            DownloadNetworkPolicy.WIFI_OR_MOBILE ->
                currentKind(context) == NetworkKind.WIFI ||
                    currentKind(context) == NetworkKind.MOBILE
            DownloadNetworkPolicy.ANY ->
                currentKind(context) != NetworkKind.OFFLINE
        }
    }

    /**
     * Registers a callback fired (on a binder thread) whenever the
     * default network or its capabilities change. Returns an
     * unregister action. Callers must hop to the main thread.
     */
    fun observe(context: Context, onChange: () -> Unit): () -> Unit {
        val manager = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return {}
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onChange()
            override fun onLost(network: Network) = onChange()
            override fun onCapabilitiesChanged(
                network: Network,
                capabilities: NetworkCapabilities,
            ) = onChange()
        }
        return try {
            manager.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(
                        NetworkCapabilities.NET_CAPABILITY_INTERNET,
                    )
                    .build(),
                callback,
            )
            val unregister: () -> Unit = {
                try {
                    manager.unregisterNetworkCallback(callback)
                } catch (e: Exception) {
                    // Already unregistered.
                }
            }
            unregister
        } catch (e: Exception) {
            val noop: () -> Unit = {}
            noop
        }
    }
}
