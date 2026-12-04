package app.hack.eightballpool;

import android.content.Context;
import android.content.Intent;

import androidx.core.content.ContextCompat;

public class Control {
    public static void start(Context context) {
        Helper.startGame(context);
        ContextCompat.startForegroundService(context, new Intent(context, ViewService.class));
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, ViewService.class));
    }
}
