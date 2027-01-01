package com.jgx.launcher;

import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import java.util.Set;

/** "Usar como principal": que el boton Inicio abra este launcher, de lo mas liviano a lo mas pesado (Android primero, accesibilidad despues). */
final class HomeRole {
    static final int REQUEST = 71;
    private static boolean asked;   // fue a elegir el launcher en Android: al volver se mira si quedo

    private HomeRole() { }

    private static Intent home() { return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME); }

    static boolean isDefault(Context c) {
        ResolveInfo r = c.getPackageManager().resolveActivity(home(), PackageManager.MATCH_DEFAULT_ONLY);
        return r != null && r.activityInfo != null && c.getPackageName().equals(r.activityInfo.packageName);
    }

    /**
     * Pantallas de inicio de las otras apps. Se guarda la clase, no solo el paquete: los Ajustes de Android traen una de respaldo
     * (FallbackHome), y por paquete entrar en Ajustes devolveria siempre al launcher.
     */
    static void rivals(Context c, Set<String> components, Set<String> packages) {
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(home(), 0)) {
            ActivityInfo a = r.activityInfo;
            if (a == null || a.packageName.equals(c.getPackageName()) || a.name.endsWith("FallbackHome")
                    || a.packageName.equals("com.android.settings") || a.packageName.equals("com.android.tv.settings")) continue;
            components.add(a.packageName + "/" + a.name);
            if (a.targetActivity != null) components.add(a.packageName + "/" + a.targetActivity);
            packages.add(a.packageName);
        }
    }

    private static boolean serviceOn(Context c) {
        String on = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (on == null) return false;
        ComponentName me = new ComponentName(c, HomeService.class);
        for (String s : on.split(":")) if (me.equals(ComponentName.unflattenFromString(s))) return true;
        return false;
    }

    /** La pantalla de Android para elegir el launcher, o null. Muchos equipos de TV la declaran pero es una pantalla vacia ("Stub"). */
    private static Intent chooser(Context c) {
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager rm = (RoleManager) c.getSystemService(Context.ROLE_SERVICE);
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) return rm.createRequestRoleIntent(RoleManager.ROLE_HOME);
        }
        return real(c, Settings.ACTION_HOME_SETTINGS);
    }

    private static Intent real(Context c, String action) {
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(new Intent(action), 0)) {
            ActivityInfo a = r.activityInfo;
            if (a != null && a.exported && !a.name.contains("Stub")) return new Intent(action).setClassName(a.packageName, a.name);
        }
        return null;
    }

    private static AlertDialog.Builder dialog(Launcher a, String title, String msg) {
        return new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle(title).setMessage(msg);
    }

    static void open(final Launcher a) {
        boolean on = serviceOn(a);
        if (isDefault(a)) {
            AlertDialog.Builder b = dialog(a, "Usar como principal", "JGX Launcher ya es el launcher principal de este equipo."
                    + (on ? "\n\nEl servicio de accesibilidad está activado y no hace falta: apagalo para liberar memoria." : ""))
                    .setPositiveButton("Cerrar", null);
            if (on) b.setNeutralButton("Accesibilidad", (d, w) -> accessibilitySettings(a));
            b.show();
            return;
        }
        if (on) {
            dialog(a, "Usar como principal", "El botón Inicio ya abre JGX Launcher, con el servicio de accesibilidad.")
                    .setPositiveButton("Cerrar", null)
                    .setNeutralButton("Accesibilidad", (d, w) -> accessibilitySettings(a)).show();
            return;
        }
        final Intent pick = chooser(a);
        if (pick == null) { offerService(a); return; }
        dialog(a, "Usar como principal", "Android va a preguntar qué launcher usar: elegí JGX Launcher y después “Hacer predeterminada”.")
                .setPositiveButton("Continuar", (d, w) -> {
                    asked = true;
                    try { a.startActivityForResult(pick, REQUEST); }   // el pedido de rol solo funciona esperando respuesta
                    catch (RuntimeException e) { asked = false; offerService(a); }
                })
                .setNegativeButton("Cancelar", null).show();
    }

    /** De vuelta de la pantalla de Android. */
    static void onResult(Launcher a) {
        if (!asked) return;
        asked = false;
        if (isDefault(a)) Toast.makeText(a, "Listo: JGX Launcher es el principal", Toast.LENGTH_LONG).show();
        else offerService(a);
    }

    private static void offerService(final Launcher a) {
        dialog(a, "Otra forma de hacerlo", "JGX Launcher no quedó como principal. Se puede usar un servicio de accesibilidad que atiende el botón Inicio. "
                + "No lee la pantalla, pero mantiene el launcher en memoria: en equipos con poca RAM conviene desactivar el otro launcher.\n\n"
                + "Para activarlo, buscá “JGX Launcher: botón Inicio” en la lista de accesibilidad.")
                .setPositiveButton("Abrir accesibilidad", (d, w) -> accessibilitySettings(a))
                .setNegativeButton("Cancelar", null).show();
    }

    private static void accessibilitySettings(Launcher a) {
        Intent i = real(a, Settings.ACTION_ACCESSIBILITY_SETTINGS);
        if (i != null) { a.start(i); return; }
        // hay teles que solo llegan a ese menu desde los Ajustes generales (visto en la Motorola)
        dialog(a, "Accesibilidad", "En los Ajustes, entrá a Preferencias del dispositivo (o Sistema) > Accesibilidad. "
                + "Si este equipo no muestra ese menú, se puede activar desde una PC, por ADB.")
                .setPositiveButton("Abrir Ajustes", (d, w) -> a.start(new Intent(Settings.ACTION_SETTINGS)))
                .setNegativeButton("Cerrar", null).show();
    }
}
