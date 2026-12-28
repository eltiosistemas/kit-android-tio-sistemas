// Cuenta las notificaciones de cada app. No lee ni guarda su contenido.
package com.tiosistemas.launchermatrix

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class Avisos : NotificationListenerService() {
    private val h = Handler(Looper.getMainLooper())
    private val contar = Runnable {
        val um = getSystemService(UserManager::class.java)
        val orden = try { currentRanking } catch (_: Exception) { null }
        val r = Ranking()
        val l = try { activeNotifications.orEmpty() } catch (_: Exception) { emptyArray<StatusBarNotification>() }
        cuenta = l.filter { s ->
            s.isClearable && s.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                (orden == null || !orden.getRanking(s.key, r) || r.canShowBadge())
        }.groupingBy { "${it.packageName}@${um.getSerialNumberForUser(it.user)}" }.eachCount()
        alCambiar?.invoke()
    }

    private fun pronto() { h.removeCallbacks(contar); h.postDelayed(contar, 300) }

    override fun onListenerConnected() = pronto()
    override fun onListenerDisconnected() { h.removeCallbacks(contar); cuenta = emptyMap(); alCambiar?.invoke() }
    override fun onNotificationPosted(s: StatusBarNotification?) = pronto()
    override fun onNotificationRemoved(s: StatusBarNotification?) = pronto()

    companion object {
        /** paquete@perfil -> número de avisos. Solo se usa desde el hilo principal. */
        var cuenta: Map<String, Int> = emptyMap(); private set
        var alCambiar: (() -> Unit)? = null

        fun permitido(c: Context): Boolean {
            val yo = ComponentName(c, Avisos::class.java)
            return Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty()
                .split(':').any { ComponentName.unflattenFromString(it) == yo }
        }
    }
}
