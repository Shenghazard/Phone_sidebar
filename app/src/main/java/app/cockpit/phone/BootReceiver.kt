package app.cockpit.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (Prefs(ctx).enabled) runCatching { CockpitService.start(ctx) }
        RingsWidget.updateAll(ctx)
    }
}
