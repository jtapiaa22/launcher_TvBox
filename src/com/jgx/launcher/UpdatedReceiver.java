package com.jgx.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** El launcher se acaba de actualizar: vuelve al frente, para que no quede a la vista la app que estaba abierta detras. */
public class UpdatedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) return;
        Updater.apk(c).delete();
        if (!Updater.takeInstalling(c)) return;   // se instalo por ADB o a mano: no interrumpir lo que se este viendo
        try { c.startActivity(new Intent(c, Launcher.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (RuntimeException ignored) { }
    }
}
