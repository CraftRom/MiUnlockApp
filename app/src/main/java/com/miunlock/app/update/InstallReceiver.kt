package com.miunlock.app.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import com.miunlock.app.MiUnlockApp

/** Отримує від системи хід встановлення. Після успіху процес завершується, тож цей випадок зазвичай сюди не доходить. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) =
        (context.applicationContext as MiUnlockApp).container.updater.onSessionResult(
            id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0),
            status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
            message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
            confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java),
        )
}
