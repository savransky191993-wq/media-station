package media.savransky.station;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Media Station обновилась — сразу открываем её снова (системных кнопок «Домой» может не быть). */
public class UpdatedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent in) {
        try { VolumeService.ensureEnabled(c.getApplicationContext()); } catch (Throwable ignored) { }
        try {
            Intent i = new Intent(c, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            c.startActivity(i);
        } catch (Throwable ignored) { }
    }
}
