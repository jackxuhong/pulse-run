package app.pulse.run

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Opens Pulse Run when the treadmill console starts, if that setting is on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Prefs(ctx).startOnBoot) return
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
