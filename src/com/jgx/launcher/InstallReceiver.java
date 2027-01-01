package com.jgx.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** Respuesta de PackageInstaller al actualizar el launcher: abre la confirmacion de Android o avisa por que fallo. */
public class InstallReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (st == PackageInstaller.STATUS_SUCCESS) return;   // Android ya reemplazo el launcher y lo vuelve a abrir
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm == null) return;
            try { c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (RuntimeException e) { toast(c, "No se pudo abrir el instalador de Android"); }
            return;
        }
        String detail = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        toast(c, st == PackageInstaller.STATUS_FAILURE_ABORTED ? "Actualización cancelada"
                : st == PackageInstaller.STATUS_FAILURE_CONFLICT ? "El launcher instalado tiene otra firma: hay que desinstalarlo primero"
                : st == PackageInstaller.STATUS_FAILURE_STORAGE ? "No hay espacio para actualizar"
                : "No se pudo actualizar" + (detail == null ? "" : ": " + detail));
    }

    private static void toast(Context c, String s) { Toast.makeText(c, s, Toast.LENGTH_LONG).show(); }
}
