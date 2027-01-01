package com.jgx.launcher;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

import java.util.HashSet;
import java.util.Set;

/**
 * Opcional y apagado de fabrica: el boton Inicio abre este launcher aunque Android tenga otro como principal. Lo prende la persona en
 * los ajustes de accesibilidad, para equipos donde no se puede elegir el launcher ni desactivar el original.
 * No consulta nada por su cuenta: Android solo lo llama al apretar teclas y cuando se abre una pantalla de los OTROS launchers.
 * Si este launcher ya es el principal, se desentiende de las teclas y no recibe ningun evento.
 */
public class HomeService extends AccessibilityService {
    private static final long BOOT_MS = 3 * 60 * 1000;
    private static final long WINDOW_MS = 10 * 1000, REST_MS = 30 * 1000;
    private static final long SAME_MS = 400;   // una misma aparicion del otro launcher manda varios avisos
    private static final int MAX_JUMPS = 6;

    private final Set<String> rivals = new HashSet<>();   // "paquete/clase" de las pantallas de inicio ajenas
    private boolean homeDown;
    private long windowStart, restUntil, lastJump;
    private int jumps;
    private BroadcastReceiver packages;

    @Override
    protected void onServiceConnected() {
        configure();
        packages = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { configure(); }
        };
        IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packages, f);   // solo avisos del sistema: no hace falta RECEIVER_EXPORTED
        // recien encendida la caja, el otro launcher ya esta en pantalla antes de que Android conecte este servicio
        if (!rivals.isEmpty() && !HomeRole.isDefault(this) && SystemClock.elapsedRealtime() < BOOT_MS) goHome();
    }

    /** Escucha solo a los otros launchers, y las teclas solo si hace falta. */
    private void configure() {
        boolean needed = !HomeRole.isDefault(this);
        rivals.clear();
        Set<String> pkgs = new HashSet<>();
        if (needed) HomeRole.rivals(this, rivals, pkgs);
        pkgs.add(getPackageName());   // una lista vacia significaria "todas las apps"
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        info.packageNames = pkgs.toArray(new String[0]);
        if (needed) info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        else info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        setServiceInfo(info);
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_HOME) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() > 0) return homeDown;
            if (HomeRole.isDefault(this)) { configure(); return false; }   // lo eligieron como principal despues de prender esto
            homeDown = true;
            goHome();
            return true;
        }
        boolean ours = homeDown;
        homeDown = false;
        return ours;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getPackageName() == null || e.getClassName() == null) return;
        if (!rivals.contains(e.getPackageName() + "/" + e.getClassName())) return;
        if (HomeRole.isDefault(this)) { configure(); return; }
        // freno: si el otro launcher insiste en volver, se lo deja tranquilo un rato en vez de pelear sin fin
        long now = SystemClock.elapsedRealtime();
        if (now < restUntil || now - lastJump < SAME_MS) return;
        if (now - windowStart > WINDOW_MS) { windowStart = now; jumps = 0; }
        if (++jumps > MAX_JUMPS) { restUntil = now + REST_MS; return; }
        lastJump = now;
        goHome();
    }

    private void goHome() {
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setClass(this, Launcher.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException ignored) { }
    }

    @Override public void onInterrupt() { }

    @Override
    public void onDestroy() {
        if (packages != null) { unregisterReceiver(packages); packages = null; }
        super.onDestroy();
    }
}
