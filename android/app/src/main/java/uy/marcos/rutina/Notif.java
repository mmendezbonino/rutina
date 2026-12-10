package uy.marcos.rutina;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Alarma del fin del descanso: la programa el sistema, así suena aunque la app esté cerrada o la pantalla apagada. */
final class Notif {
    static final String CH = "descanso2"; // sin sonido propio: el pitido lo hace beep() por el canal de la música
    static final String OLD_CH = "descanso";
    static final int ID = 5;
    static final long[] VIB = {0, 300, 120, 300, 120, 300};

    static void channel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        try { nm.deleteNotificationChannel(OLD_CH); } catch (Exception e) { /* ya no estaba */ }
        NotificationChannel ch = new NotificationChannel(CH, "Fin del descanso", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Aviso cuando termina el descanso entre series");
        ch.enableVibration(true);
        ch.setVibrationPattern(VIB);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
        NotificationChannel r = new NotificationChannel(CH_REM, "Recordatorio de la pulsera", NotificationManager.IMPORTANCE_HIGH);
        r.setDescription("Te recuerda arrancar y terminar el ejercicio en la pulsera");
        r.enableVibration(true);
        r.setVibrationPattern(new long[]{0, 400});
        r.setSound(null, null);
        nm.createNotificationChannel(r);
    }

    static final String CH_REM = "recordatorio";
    static final int ID_REM = 8;

    /** Aviso corto (llega a la pulsera): arrancar / terminar el ejercicio. */
    static void remind(Context c, String title, String text) {
        try {
            channel(c);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CH_REM) : new Notification.Builder(c);
            b.setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
                    .setAutoCancel(true).setColor(0xFF0B2A6B).setCategory(Notification.CATEGORY_REMINDER)
                    .setTimeoutAfter(120000).setContentIntent(openIntent(c, 7));
            c.getSystemService(NotificationManager.class).notify(ID_REM, b.build());
        } catch (Exception e) { /* sin permiso de notificaciones */ }
    }

    private static PendingIntent alarmIntent(Context c) {
        Intent i = new Intent(c, RestReceiver.class);
        return PendingIntent.getBroadcast(c, 1, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent openIntent(Context c, int code) {
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void schedule(Context c, long at) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent p = alarmIntent(c);
        am.cancel(p);
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
            return;
        }
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, openIntent(c, 2)), p);
    }

    static void cancel(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.cancel(alarmIntent(c));
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(ID);
    }

    static void show(Context c) {
        channel(c);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CH) : new Notification.Builder(c);
        b.setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Descanso terminado")
                .setContentText("Arrancá la próxima serie")
                .setAutoCancel(true)
                .setContentIntent(openIntent(c, 3))
                .setCategory(Notification.CATEGORY_ALARM);
        if (Build.VERSION.SDK_INT < 26) {
            b.setPriority(Notification.PRIORITY_HIGH).setVibrate(VIB);
        }
        try {
            ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(ID, b.build());
        } catch (SecurityException e) {
            // sin permiso de notificaciones
        }
    }

    private static long lastFire = 0;

    /** Fin del descanso: notificación + vibración + pitido. Si ya avisó hace instantes (el servicio y la alarma de respaldo) no repite. */
    static synchronized void fire(Context c) {
        long now = System.currentTimeMillis();
        if (now - lastFire < 10000) return;
        lastFire = now;
        RestService.end = 0;
        show(c);
        beep(c);
    }

    /**
     * Tres pitidos por el canal de la música: suenan aunque el celular esté en vibrar.
     * Si está activado "bajar la música", la música que estés escuchando baja el volumen mientras suenan y después vuelve.
     */
    static void beep(Context c) {
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable release = null;
        if (c.getSharedPreferences("rutina", Context.MODE_PRIVATE).getBoolean("duck", true) && Build.VERSION.SDK_INT >= 26) {
            try {
                final android.media.AudioManager am = c.getSystemService(android.media.AudioManager.class);
                final android.media.AudioFocusRequest fr = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(new android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                        .build();
                am.requestAudioFocus(fr);
                release = () -> { try { am.abandonAudioFocusRequest(fr); } catch (Exception e) { /* nada */ } };
            } catch (Exception e) { release = null; }
        }
        try {
            final android.media.ToneGenerator tg = new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 100);
            for (int k = 0; k < 3; k++) h.postDelayed(() -> tg.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 180), 150 + k * 320L);
            h.postDelayed(tg::release, 1550);
        } catch (Exception e) { /* sin audio */ }
        if (release != null) h.postDelayed(release, 1700);
    }

    static String status(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        boolean on = nm.areNotificationsEnabled();
        int imp = -1;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = nm.getNotificationChannel(CH);
            imp = ch == null ? -1 : ch.getImportance();
        }
        boolean exact = true;
        if (Build.VERSION.SDK_INT >= 31) exact = ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).canScheduleExactAlarms();
        return "{\"on\":" + on + ",\"imp\":" + imp + ",\"exact\":" + exact + ",\"sdk\":" + Build.VERSION.SDK_INT + "}";
    }

    private Notif() {}
}
