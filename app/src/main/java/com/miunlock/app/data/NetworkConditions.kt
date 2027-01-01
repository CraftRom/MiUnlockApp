package com.miunlock.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.telephony.TelephonyManager
import com.miunlock.app.domain.NetworkConditions
import com.miunlock.app.domain.PowerState
import com.miunlock.app.domain.ProxySettings
import com.miunlock.app.domain.Transport
import com.miunlock.app.domain.isLocalHost

/** Слабший сигнал Wi-Fi губить пакети. */
private const val WEAK_WIFI_DBM = -72
private const val BAND_24_END_MHZ = 2_500

/**
 * @param mobile заявка йде через мобільний інтернет: вади Wi-Fi їй байдужі. VPN і приватний DNS — ні,
 * вони діють на весь телефон.
 */
fun readNetwork(context: Context, proxy: ProxySettings, mobile: Boolean): NetworkConditions {
    val usual = readNetwork(context, proxy)
    if (!mobile || (!usual.offline && usual.transport == Transport.CELLULAR)) return usual
    if (!isMobileReady(context)) return usual.copy(mobileMissing = true)
    return usual.copy(
        transport = Transport.CELLULAR,
        mobileByChoice = true,
        offline = false,
        captive = false,
        unverified = false,
        weakSignal = false,
        slowBand = false,
    )
}

/** Є SIM і ввімкнено мобільний інтернет. Чого система не каже, те перешкодою не вважаємо. */
private fun isMobileReady(context: Context): Boolean {
    val phone = context.getSystemService(TelephonyManager::class.java) ?: return false
    return phone.simState == TelephonyManager.SIM_STATE_READY && try {
        phone.isDataEnabled
    } catch (_: SecurityException) {
        true
    }
}

fun readNetwork(context: Context, proxy: ProxySettings): NetworkConditions {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val network = manager?.activeNetwork
    val now = network?.let(manager::getNetworkCapabilities)
        ?: return NetworkConditions(offline = true, proxy = proxy.isEnabled)
    val transport = transportOf(now)
    val wifi = transport == Transport.WIFI && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val online = now.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    return NetworkConditions(
        offline = !online,
        vpn = now.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
        // Ім’я є, лише коли людина сама вписала сервер; автоматичний режим не заважає.
        privateDns = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            !manager.getLinkProperties(network)?.privateDnsServerName.isNullOrBlank(),
        proxy = proxy.isEnabled,
        proxyBlocked = proxy.isEnabled && isLocalHost(proxy.host) && !localNetworkAllowed(context),
        transport = transport,
        captive = now.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
        unverified = online && !now.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        weakSignal = wifi && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            now.signalStrength != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && now.signalStrength < WEAK_WIFI_DBM,
        slowBand = wifi && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ((now.transportInfo as? WifiInfo)?.frequency ?: 0) in 1..BAND_24_END_MHZ,
    )
}

/** До Android 17 окремого дозволу на локальну мережу немає. */
fun localNetworkAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
        context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

/** Під VPN видно й мережу, якою він іде. */
private fun transportOf(capabilities: NetworkCapabilities): Transport = when {
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Transport.WIFI
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Transport.CELLULAR
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Transport.ETHERNET
    else -> Transport.OTHER
}

fun readPower(context: Context): PowerState {
    val battery = context.getSystemService(BatteryManager::class.java)
    return PowerState(
        saver = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true,
        percent = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 1..100 },
        charging = battery?.isCharging == true,
    )
}
