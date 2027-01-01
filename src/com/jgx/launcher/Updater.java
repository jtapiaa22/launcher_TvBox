package com.jgx.launcher;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Actualiza el launcher desde las Releases de GitHub (mismo esquema que Descargol): mira a que tag redirige /releases/latest
 * (sin la API, que limita las consultas por IP), compara con la version instalada, baja el APK de la variante de este Android y se lo
 * pasa a la pantalla de instalacion de Android, que pide confirmacion y solo acepta un APK firmado con la misma clave.
 * Se usa esa pantalla (y no una sesion propia de PackageInstaller) porque Android cierra el launcher mientras lo reemplaza: cualquier
 * cartel nuestro desaparece ahi, y quedaba a la vista la app que estuviera detras.
 */
final class Updater {
    private static final String REPO = "jtapiaa22/launcher_TvBox";
    private static final long CHECK_EVERY_MS = 12L * 60 * 60 * 1000;
    private static final long RETRY_MS = 10L * 60 * 1000;   // sin red (o recien prendida la caja): cada cuanto se reintenta
    private static final Pattern TAG = Pattern.compile("/releases/tag/[vV]?([0-9]+(?:\\.[0-9]+)*)$");

    private static long lastTry = -RETRY_MS;
    private static final long PENDING_MS = 10L * 60 * 1000;
    private static Dialog cover;   // "Actualizando el launcher", detras de la pantalla de instalacion de Android
    private static boolean handedOff;   // el cartel ya cedio la pantalla al instalador: si volvemos, se cancelo o fallo

    private Updater() { }

    // ---- version

    static String current(Context c) {
        try {
            String v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            return v == null ? "0" : v;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) { return "0"; }
    }

    /** "1.2.10" contra "1.2.9", numero por numero. */
    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int c = Integer.compare(num(x, i), num(y, i));
            if (c != 0) return c;
        }
        return 0;
    }

    private static int num(String[] p, int i) {
        try { return i < p.length ? Integer.parseInt(p[i]) : 0; } catch (NumberFormatException e) { return 0; }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("launcher", Context.MODE_PRIVATE); }

    /** La version nueva ya encontrada, o null si no hay (o ya se instalo). */
    static String available(Context c) {
        String v = prefs(c).getString("update_version", "0");
        return compare(v, current(c)) > 0 ? v : null;
    }

    // ---- red (siempre fuera del hilo principal)

    private static HttpURLConnection connect(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "JGX-Launcher");
        return c;
    }

    /** Version de la ultima release; "0" si el repo todavia no tiene ninguna. La deja anotada en las preferencias. */
    private static String latest(Context ctx) throws IOException {
        HttpURLConnection c = connect("https://github.com/" + REPO + "/releases/latest");
        String version;
        try {
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("HEAD");
            int code = c.getResponseCode();
            String loc = c.getHeaderField("Location");
            if (code < 300 || code > 399 || loc == null) throw new IOException("HTTP " + code);
            Matcher m = TAG.matcher(loc);
            if (m.find()) version = m.group(1);
            else if (loc.endsWith("/releases")) version = "0";
            else throw new IOException("respuesta inesperada");
        } finally { c.disconnect(); }
        prefs(ctx).edit().putLong("update_checked", System.currentTimeMillis()).putString("update_version", version).apply();
        return version;
    }

    private static void copy(String url, OutputStream out) throws IOException {
        HttpURLConnection c = connect(url);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) { pipe(in, out); }
        } finally { c.disconnect(); }
    }

    private static void pipe(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[32 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static String notes(String version) {
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            copy("https://raw.githubusercontent.com/" + REPO + "/main/docs/novedades/v" + version + ".md", b);
            return b.toString("UTF-8").trim();
        } catch (IOException e) { return ""; }
    }

    static File apk(Context c) { return new File(c.getCacheDir(), "actualizacion.apk"); }

    private static void download(Context c, String version) throws IOException {
        String variant = Build.VERSION.SDK_INT >= 28 ? "moderno" : "clasico";   // igual que install.ps1
        File f = apk(c);
        try (OutputStream out = new FileOutputStream(f)) {
            copy("https://github.com/" + REPO + "/releases/download/v" + version + "/JGX-Launcher-" + variant + ".apk", out);
        }
        PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
        if (pi == null || !c.getPackageName().equals(pi.packageName)) throw new IOException("el archivo no es el launcher");
    }

    // ---- busqueda sola: como maximo cada 12 horas; si hay version nueva aparece el boton en la barra de arriba

    static void autoCheck(final Launcher a) {
        long now = System.currentTimeMillis(), last = prefs(a).getLong("update_checked", 0);
        if (now >= last && now - last < CHECK_EVERY_MS) return;   // now < last: la caja arranco con la hora atrasada
        if (SystemClock.elapsedRealtime() - lastTry < RETRY_MS) return;
        lastTry = SystemClock.elapsedRealtime();
        final String before = available(a);
        final Context ctx = a.getApplicationContext();
        new Thread(() -> {
            try { latest(ctx); } catch (Exception e) { return; }
            String v = available(ctx);
            if (v != null && !v.equals(before)) a.runOnUiThread(a::refreshWhenVisible);
        }).start();
    }

    // ---- a pedido: buscar, mostrar novedades, bajar e instalar

    private static boolean gone(Launcher a) { return a.isFinishing() || a.isDestroyed(); }

    private static AlertDialog.Builder dialog(Launcher a, String title, String msg) {
        return new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle(title).setMessage(msg);
    }

    static void open(final Launcher a) {
        final AlertDialog wait = dialog(a, "Actualizar launcher", "Buscando actualizaciones…").setNegativeButton("Cancelar", null).show();
        new Thread(() -> {
            String found = null, notes = "", error = null;
            try {
                found = latest(a.getApplicationContext());
                if (compare(found, current(a)) > 0) notes = notes(found);
            } catch (Exception e) { error = "No se pudo buscar. Revisá la conexión y que la fecha y la hora estén bien."; }
            final String v = found, n = notes, err = error;
            a.runOnUiThread(() -> {
                if (gone(a) || !wait.isShowing()) return;   // lo cancelo
                wait.dismiss();
                String cur = current(a);
                if (err != null) dialog(a, "Actualizar launcher", err).setPositiveButton("Cerrar", null).show();
                else if (compare(v, cur) <= 0) dialog(a, "Actualizar launcher", "Ya tenés la última versión (" + cur + ").")
                        .setPositiveButton("Cerrar", null).show();
                else dialog(a, "Versión " + v + " disponible", "Tenés la " + cur + "." + (n.isEmpty() ? "" : "\n\n" + n))
                        .setPositiveButton("Actualizar", (d, w) -> fetch(a, v))
                        .setNegativeButton("Ahora no", null).show();
            });
        }).start();
    }

    private static void fetch(final Launcher a, final String version) {
        final AlertDialog wait = dialog(a, "Versión " + version, "Descargando…").setNegativeButton("Cancelar", null).show();
        new Thread(() -> {
            String error = null;
            try { download(a.getApplicationContext(), version); }
            catch (Exception e) { error = "No se pudo descargar (" + e.getMessage() + "). Probá de nuevo."; }
            final String err = error;
            a.runOnUiThread(() -> {
                if (gone(a) || !wait.isShowing()) return;
                wait.dismiss();
                if (err != null) dialog(a, "Actualizar launcher", err).setPositiveButton("Cerrar", null).show();
                else install(a);
            });
        }).start();
    }

    private static void install(final Launcher a) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            dialog(a, "Permitir la instalación", "Por única vez, Android necesita que habilites a JGX Launcher para instalar apps. "
                    + "Se va a abrir la configuración: activalo y volvé con Atrás.")
                    .setPositiveButton("Abrir configuración", (d, w) -> {
                        mark(a, "update_pending");
                        a.start(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
                    })
                    .setNegativeButton("Cancelar", null).show();
            return;
        }
        showCover(a);
        mark(a, "update_installing");
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(ApkProvider.uri(a), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        // en otra tarea (la nuestra se cierra) y de cero: si no, reaparece el "App instalada" de la vez anterior
                        | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        try { a.startActivity(i); }
        catch (RuntimeException e) {
            hideCover();
            takeInstalling(a);
            Toast.makeText(a, "No se pudo abrir el instalador de Android", Toast.LENGTH_LONG).show();
        }
    }

    /** Cartel a pantalla completa: tapa el inicio mientras Android prepara la instalacion. Atras lo cierra, para no dejar la caja trabada. */
    private static void showCover(Launcher a) {
        hideCover();
        float d = a.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xFF0B0D12);
        box.addView(new ProgressBar(a));
        box.addView(line(a, "Actualizando el launcher", 28, Color.WHITE, (int) (24 * d)));
        box.addView(line(a, "Confirmá en la pantalla de Android y esperá unos segundos. No apagues el equipo.", 16, 0xFFB8BECC, (int) (10 * d)));
        cover = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        cover.setContentView(box);
        cover.show();
    }

    private static TextView line(Context c, String text, int sp, int color, int top) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, top, 0, 0);
        return t;
    }

    private static void hideCover() {
        handedOff = false;
        if (cover == null) return;
        try { cover.dismiss(); } catch (RuntimeException ignored) { }
        cover = null;
    }

    // Marcas con hora en las preferencias: Android cierra el launcher al cambiar el permiso y al reemplazarlo, una variable se perderia.
    // commit(): apply() puede no llegar a escribirse antes de ese cierre.
    private static void mark(Context c, String key) { prefs(c).edit().putLong(key, System.currentTimeMillis()).commit(); }

    private static boolean take(Context c, String key) {
        long t = prefs(c).getLong(key, 0), ago = System.currentTimeMillis() - t;
        if (t == 0) return false;
        prefs(c).edit().remove(key).commit();
        return ago >= 0 && ago < PENDING_MS;
    }

    /** true si la actualizacion que acaba de terminar la pidio la persona desde el launcher. */
    static boolean takeInstalling(Context c) { return take(c, "update_installing"); }

    static void onPause() { if (cover != null) handedOff = true; }

    static void onDestroy() { hideCover(); }

    /** De vuelta en el launcher: se saca el cartel (se cancelo la instalacion) o se sigue, si venia de habilitar el permiso. */
    static void onResume(Launcher a) {
        if (handedOff) { hideCover(); takeInstalling(a); }
        if (!take(a, "update_pending")) return;
        if (Build.VERSION.SDK_INT >= 26 && apk(a).isFile() && a.getPackageManager().canRequestPackageInstalls()) install(a);
    }
}
